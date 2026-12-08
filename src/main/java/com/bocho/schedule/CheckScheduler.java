package com.bocho.schedule;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.monitor.Monitor;
import com.bocho.monitor.MonitorRepository;
import com.bocho.schedule.MonitorScheduleStore.DueMonitor;

/**
 * 스케줄러 (당직사관). 한 번 실행({@link #runOnce()})할 때마다:
 * <ol>
 * <li>분산 락 획득 시도 → 실패하면 이번 차례는 건너뜀 (다른 인스턴스가 처리 중)</li>
 * <li>Redis ZSET에서 score ≤ 지금 인 모니터를 최대 batchSize개 꺼냄</li>
 * <li>DB에서 모니터 정보를 읽어 지시서를 {@code check.request}에 발행. DB에 없거나 정지된 모니터는 스케줄에서 제거</li>
 * <li>발행에 성공한 모니터만 다음 시각(지금 + 주기)으로 score 갱신. 실패하면 score를 그대로 둬서 다음 차례에 다시 시도</li>
 * <li>락 해제</li>
 * </ol>
 * 1초마다 자동으로 부르는 쪽은 {@link CheckSchedulerTrigger}.
 */
@Component
public class CheckScheduler {

	public static final String LOCK_KEY = "bocho:lock:scheduler";

	private static final Logger log = LoggerFactory.getLogger(CheckScheduler.class);

	private final MonitorScheduleStore scheduleStore;

	private final RedisLock lock;

	private final MonitorRepository monitorRepository;

	private final CheckRequestPublisher publisher;

	private final Clock clock;

	private final SchedulerProperties properties;

	public CheckScheduler(MonitorScheduleStore scheduleStore, RedisLock lock, MonitorRepository monitorRepository,
			CheckRequestPublisher publisher, Clock clock, SchedulerProperties properties) {
		this.scheduleStore = scheduleStore;
		this.lock = lock;
		this.monitorRepository = monitorRepository;
		this.publisher = publisher;
		this.clock = clock;
		this.properties = properties;
	}

	public TickResult runOnce() {
		Optional<String> token = this.lock.tryAcquire(LOCK_KEY, this.properties.lockTtl());
		if (token.isEmpty()) {
			return TickResult.SKIPPED;
		}
		try {
			return publishDueChecks();
		}
		finally {
			this.lock.release(LOCK_KEY, token.get());
		}
	}

	private TickResult publishDueChecks() {
		long startedAt = System.nanoTime();
		long now = this.clock.millis();
		List<DueMonitor> due = this.scheduleStore.findDue(now, this.properties.batchSize());
		if (due.isEmpty()) {
			return new TickResult(true, 0, 0, 0);
		}

		Map<Long, Monitor> monitors = this.monitorRepository
			.findAllById(due.stream().map(DueMonitor::monitorId).toList())
			.stream()
			.collect(Collectors.toMap(Monitor::getId, Function.identity()));

		int removed = 0;
		List<Pending> pending = new ArrayList<>();
		for (DueMonitor item : due) {
			Monitor monitor = monitors.get(item.monitorId());
			if (monitor == null || !monitor.isEnabled()) {
				// 삭제·정지됐는데 스케줄에 남아 있던 것 → 발행하지 않고 정리
				this.scheduleStore.remove(item.monitorId());
				removed++;
				continue;
			}
			try {
				pending.add(new Pending(monitor, this.publisher.publish(toMessage(monitor, item))));
			}
			catch (RuntimeException ex) {
				// 브로커에 연결할 수 없으면 send()가 바로 예외를 던진다. 나머지도 실패할 것이므로 이번 차례는 여기서 멈춘다
				log.warn("check.request 발행 실패, 이번 차례 중단 (monitorId={}): {}", monitor.getId(), ex.getMessage());
				break;
			}
		}

		int published = 0;
		int failed = due.size() - removed - pending.size();
		long deadline = System.nanoTime() + this.properties.sendTimeout().toNanos();
		for (Pending item : pending) {
			try {
				item.future().get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
				long next = now + item.monitor().getIntervalSeconds() * 1000L;
				this.scheduleStore.rescheduleIfPresent(item.monitor().getId(), next);
				published++;
			}
			catch (Exception ex) {
				if (ex instanceof InterruptedException) {
					Thread.currentThread().interrupt();
				}
				failed++;
				log.warn("check.request 발행 실패, 다음 차례에 재시도 (monitorId={}): {}", item.monitor().getId(),
						ex.toString());
			}
		}

		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
		if (published > 0) {
			log.info("check.request 발행 {}건, 소요 {}ms", published, elapsedMs);
		}
		if (failed > 0) {
			log.warn("check.request 발행 실패 {}건 (스케줄 유지)", failed);
		}
		return new TickResult(true, published, failed, removed);
	}

	private CheckRequestMessage toMessage(Monitor monitor, DueMonitor item) {
		OffsetDateTime scheduledAt = OffsetDateTime.ofInstant(Instant.ofEpochMilli(item.scheduledAtMillis()),
				this.clock.getZone());
		return new CheckRequestMessage(UUID.randomUUID().toString(), monitor.getId(), monitor.getType(),
				monitor.getTarget(), monitor.getTimeoutSeconds(), monitor.getExpectedStatusMin(),
				monitor.getExpectedStatusMax(), scheduledAt);
	}

	private record Pending(Monitor monitor, CompletableFuture<?> future) {
	}

	/**
	 * 한 차례 실행 결과.
	 * @param lockAcquired 락을 얻어 실제로 실행했는지
	 * @param published 발행 성공 수
	 * @param failed 발행 실패 수 (score 유지)
	 * @param removed 삭제·정지돼서 스케줄에서 뺀 수
	 */
	public record TickResult(boolean lockAcquired, int published, int failed, int removed) {

		static final TickResult SKIPPED = new TickResult(false, 0, 0, 0);

	}

}
