package com.bocho.connectivity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.bocho.common.net.CheckTarget;
import com.bocho.common.text.KoreanDuration;
import com.bocho.monitor.MonitorType;
import com.bocho.worker.ReferenceProbe;

/**
 * <b>내 쪽 연결 끊김 감지</b>. Bocho 서버의 네트워크가 끊기면 감시하는 서버 20대가 한꺼번에 실패해 거짓 장애 알림 20개가 간다.
 * 그래서 "누구나 살아 있을" 기준 대상({@code bocho.connectivity.reference-targets})을 따로 확인해서,
 * 기준 대상까지 <b>모두</b> 실패하면 "상대 서버가 아니라 내 쪽 문제"로 본다.
 * <ul>
 * <li>10초마다 기준 대상을 동시에 확인한다(Kafka를 거치지 않음)</li>
 * <li>모두 실패가 연속 2번(약 20초) → <b>LOST</b>. 모니터는 3번 연속 실패(최소 1분)해야 DOWN이므로 그보다 먼저 잡힌다</li>
 * <li>하나라도 성공 → 바로 <b>OK</b></li>
 * <li>기준 대상이 없으면 <b>DISABLED</b> (기존 동작 그대로)</li>
 * </ul>
 * 상태가 바뀌면 WARN·INFO 로그와 {@link ConnectivityChangedEvent}를 남긴다 → 결과처리기가 모든 모니터의 연속 실패 수를 0으로,
 * 조회 쪽이 대시보드 캐시를 지운다. 디스코드로는 알리지 않는다(끊긴 동안은 보낼 수도 없다).
 * <p>
 * 판정은 <b>앱 메모리</b>에 두고 이 앱의 결과 처리에 쓴다(Redis가 멈춰도 판정이 된다). Redis {@value #REDIS_KEY}에는 마지막 판정을 적어 둔다(참고용).
 * 앱이 여러 대면 각 앱이 자기 판정을 쓴다 — 보통 1대로 운영하므로 충분하다.
 */
@Component
@EnableConfigurationProperties(ConnectivityProperties.class)
public class ConnectivityMonitor {

	static final String REDIS_KEY = "bocho:connectivity";

	private static final DateTimeFormatter HH_MM_SS = DateTimeFormatter.ofPattern("HH:mm:ss");

	private static final Logger log = LoggerFactory.getLogger(ConnectivityMonitor.class);

	private final List<Reference> references;

	private final List<String> targetNames;

	private final ReferenceProbe probe;

	private final ConnectivityProperties properties;

	private final StringRedisTemplate redis;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private volatile ConnectivitySnapshot snapshot;

	/** 모두 실패가 이어진 횟수와 그 첫 시각 (확인 스레드 하나에서만 바꾼다) */
	private int allFailStreak;

	private Instant firstFailAt;

	ConnectivityMonitor(ConnectivityProperties properties, ReferenceProbe probe, StringRedisTemplate redis,
			ApplicationEventPublisher events, Clock clock) {
		this.properties = properties;
		this.probe = probe;
		this.redis = redis;
		this.events = events;
		this.clock = clock;
		this.targetNames = properties.targets();
		this.references = this.targetNames.stream().map(ConnectivityMonitor::parse).toList();
		this.snapshot = this.references.isEmpty()
				? new ConnectivitySnapshot(ConnectivityStatus.DISABLED, null, this.targetNames)
				: new ConnectivitySnapshot(ConnectivityStatus.OK, clock.instant(), this.targetNames);
		log.info("끊김 감지 {}", this.references.isEmpty() ? "꺼짐 (기준 대상 없음)"
				: "켜짐: 기준 대상 " + this.targetNames + ", " + properties.checkIntervalMs() / 1000 + "초마다");
	}

	/** 지금 상태 (결과처리기·대시보드가 읽는다) */
	public ConnectivitySnapshot current() {
		return this.snapshot;
	}

	/** 첫 확인은 앱이 뜨고 한 주기 뒤 (시작 직후의 느린 DNS·연결로 판정이 흔들리지 않게) */
	@Scheduled(fixedDelayString = "${bocho.connectivity.check-interval-ms:10000}",
			initialDelayString = "${bocho.connectivity.check-interval-ms:10000}")
	void tick() {
		if (this.references.isEmpty()) {
			return;
		}
		record(probeAll());
		writeRedis();
	}

	/** 기준 대상을 동시에 확인해서 하나라도 성공했는지 */
	boolean probeAll() {
		List<Future<Boolean>> futures = new ArrayList<>();
		for (Reference reference : this.references) {
			futures.add(this.probe.probe(reference.type(), reference.target(), this.properties.timeout()));
		}
		long deadline = System.nanoTime() + this.properties.timeout().plusSeconds(1).toNanos();
		boolean anySuccess = false;
		for (Future<Boolean> future : futures) {
			try {
				long wait = Math.max(0, deadline - System.nanoTime());
				anySuccess |= Boolean.TRUE.equals(future.get(wait, TimeUnit.NANOSECONDS));
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return true; // 앱 종료 중: 판정을 바꾸지 않는다
			}
			catch (ExecutionException | TimeoutException ex) {
				future.cancel(true); // 실패로 본다
			}
		}
		return anySuccess;
	}

	/**
	 * 확인 한 번의 결과를 반영한다. {@code tick}이 부르고, 테스트는 직접 불러 LOST·OK를 만든다.
	 * @param anySuccess 기준 대상 중 하나라도 성공했는지
	 */
	public synchronized void record(boolean anySuccess) {
		if (this.snapshot.status() == ConnectivityStatus.DISABLED) {
			return;
		}
		Instant now = this.clock.instant();
		if (anySuccess) {
			this.allFailStreak = 0;
			if (this.snapshot.lost()) {
				Instant lostSince = this.snapshot.since();
				change(ConnectivityStatus.OK, now);
				log.info("내 쪽 네트워크 연결 복구(OK): 끊김 {} ({}부터) — 다시 평소대로 장애를 판정합니다",
						KoreanDuration.format(Duration.between(lostSince, now).toSeconds()), time(lostSince));
			}
			return;
		}
		if (this.allFailStreak == 0) {
			this.firstFailAt = now;
		}
		this.allFailStreak++;
		if (!this.snapshot.lost() && this.allFailStreak >= this.properties.lostAfter()) {
			change(ConnectivityStatus.LOST, this.firstFailAt);
			log.warn("내 쪽 네트워크 끊김(LOST) 감지: 기준 대상 {}이 {}번 연속 모두 응답 없음 ({}부터, {}째) — "
					+ "끊긴 동안 실패는 장애로 세지 않고 알림을 보류합니다", this.targetNames, this.allFailStreak,
					time(this.firstFailAt), KoreanDuration.format(Duration.between(this.firstFailAt, now).toSeconds()));
		}
	}

	private void change(ConnectivityStatus status, Instant since) {
		this.snapshot = new ConnectivitySnapshot(status, since, this.targetNames);
		this.events.publishEvent(new ConnectivityChangedEvent(this.snapshot));
	}

	/** 참고용으로 Redis에 마지막 판정을 적는다. 앱이 죽으면 1분 뒤 사라진다. 실패해도 판정에는 영향 없음 */
	private void writeRedis() {
		ConnectivitySnapshot s = this.snapshot;
		try {
			this.redis.opsForValue()
				.set(REDIS_KEY, s.status() + " " + ((s.since() != null) ? s.since().toString() : "-"),
						Duration.ofMillis(this.properties.checkIntervalMs() * 6));
		}
		catch (RuntimeException ex) {
			log.debug("끊김 감지 상태를 Redis에 적지 못함 (판정은 앱 메모리로 계속): {}", ex.toString());
		}
	}

	private String time(Instant instant) {
		return LocalTime.ofInstant(instant, this.clock.getZone()).format(HH_MM_SS);
	}

	/** {@code host:port} → TCP, {@code [IPv6]:port} → TCP, 그 밖(host, IPv6 그대로) → PING */
	static Reference parse(String text) {
		try {
			boolean bracketed = text.startsWith("[");
			int colon = text.lastIndexOf(':');
			boolean tcp = bracketed ? text.contains("]:") : (colon > 0 && colon == text.indexOf(':'));
			if (tcp) {
				CheckTarget target = CheckTarget.parse(MonitorType.TCP, text);
				if (target.host().isBlank() || target.port() < 1 || target.port() > 65535) {
					throw new IllegalArgumentException("포트 범위 밖");
				}
				return new Reference(MonitorType.TCP, target);
			}
			return new Reference(MonitorType.PING, CheckTarget.parse(MonitorType.PING, text));
		}
		catch (RuntimeException ex) {
			throw new IllegalArgumentException("bocho.connectivity.reference-targets 형식 오류: '" + text
					+ "' (TCP는 host:port, PING은 host)", ex);
		}
	}

	record Reference(MonitorType type, CheckTarget target) {
	}

}
