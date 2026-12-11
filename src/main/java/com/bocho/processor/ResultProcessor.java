package com.bocho.processor;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckResultMessage;
import com.bocho.check.message.FailureReason;
import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.connectivity.ConnectivityMonitor;
import com.bocho.monitor.MonitorStatus;
import com.bocho.processor.CheckResultStore.MonitorSnapshot;

/**
 * 결과처리기 (상황실). 보고서 묶음 하나를 받아:
 * <ol>
 * <li>모니터가 없거나(삭제) 정지 중인 결과는 버린다</li>
 * <li>나머지를 SQL 한 문장으로 저장한다 (같은 requestId는 한 번만)</li>
 * <li>모니터별로 예정 시각 순서대로 연속 실패를 센다 (Redis) — PING_UNAVAILABLE과 오래된 결과는 세지 않는다.
 * <b>내 쪽 네트워크가 끊긴 동안(LOST)의 실패</b>도 세지 않는다 → 새 DOWN·장애 알림 없음. 성공은 평소대로 (DOWN이면 복구)</li>
 * <li>기준에 닿으면 상태를 바꾸고(DB) 장애 이력·이벤트를 남긴다 — 상태가 <b>바뀔 때만</b> 이벤트</li>
 * </ol>
 * <pre>
 * 현재        결과   동작
 * UNKNOWN/UP  실패   횟수 +1, 기준(3) 이상이면 → DOWN + 장애 열기 + 이벤트
 * UNKNOWN     성공   → UP (이벤트 없음)
 * UP          성공   횟수 0
 * DOWN        실패   그대로 (이벤트 없음 → 같은 장애로 알림 반복 없음)
 * DOWN        성공   → UP (복구) + 장애 닫기 + 이벤트(지속 시간)
 * </pre>
 */
@Component
public class ResultProcessor {

	private static final Logger log = LoggerFactory.getLogger(ResultProcessor.class);

	private final CheckResultStore store;

	private final FailureCounter counter;

	private final StatusTransitioner transitioner;

	private final ProcessorStats stats;

	private final ProcessorProperties properties;

	private final Clock clock;

	private final ConnectivityMonitor connectivity;

	/** monitorId → 마지막으로 PING_UNAVAILABLE 경고를 찍은 시각 */
	private final Map<Long, Instant> pingWarnedAt = new ConcurrentHashMap<>();

	ResultProcessor(CheckResultStore store, FailureCounter counter, StatusTransitioner transitioner,
			ProcessorStats stats, ProcessorProperties properties, Clock clock, ConnectivityMonitor connectivity) {
		this.store = store;
		this.counter = counter;
		this.transitioner = transitioner;
		this.stats = stats;
		this.properties = properties;
		this.clock = clock;
		this.connectivity = connectivity;
	}

	public void process(List<CheckResultMessage> results) {
		if (results.isEmpty()) {
			return;
		}
		Map<Long, MonitorSnapshot> monitors = this.store
			.loadMonitors(results.stream().map(CheckResultMessage::monitorId).distinct().toList());
		List<CheckResultMessage> accepted = new ArrayList<>();
		for (CheckResultMessage result : results) {
			MonitorSnapshot monitor = monitors.get(result.monitorId());
			if (monitor != null && monitor.enabled()) {
				accepted.add(result);
			}
		}
		this.stats.recordReceived(results.size(), results.size() - accepted.size());
		if (accepted.isEmpty()) {
			return;
		}
		int inserted = this.store.save(accepted);
		this.stats.recordSaved(inserted, accepted.size() - inserted);

		// 모니터별로 예정 시각 순서대로 센다
		Map<Long, List<CheckResultMessage>> byMonitor = new LinkedHashMap<>();
		accepted.stream()
			.sorted(Comparator.comparing(CheckResultMessage::scheduledAt))
			.forEach(r -> byMonitor.computeIfAbsent(r.monitorId(), id -> new ArrayList<>()).add(r));
		byMonitor.forEach((id, list) -> judge(monitors.get(id), list));
	}

	private void judge(MonitorSnapshot monitor, List<CheckResultMessage> results) {
		MonitorStatus status = monitor.status();
		boolean lost = this.connectivity.current().lost();
		for (CheckResultMessage result : results) {
			if (lost && !result.success()) {
				// 내 쪽 끊김: 상대 서버 탓인지 알 수 없는 실패 → 기록만 남기고 판정에서 뺀다 (DOWN이면 DOWN 그대로)
				this.stats.recordConnectivityHeld();
				continue;
			}
			if (result.failureReason() == FailureReason.PING_UNAVAILABLE) {
				this.stats.recordPingUnavailable();
				warnPingUnavailable(monitor);
				continue;
			}
			long fails;
			try {
				fails = this.counter.count(monitor.id(), result.scheduledAt().toInstant().toEpochMilli(),
						result.success());
			}
			catch (RuntimeException ex) {
				// Redis 장애: 기록은 이미 저장됨. 판정만 건너뛴다 (Redis가 돌아오면 횟수는 0부터 다시)
				log.warn("연속 실패 횟수를 셀 수 없어 판정 건너뜀 (monitorId={}): {}", monitor.id(), ex.toString());
				return;
			}
			if (fails == FailureCounter.STALE) {
				this.stats.recordStale();
				continue;
			}
			status = apply(monitor, status, result, fails);
		}
	}

	private MonitorStatus apply(MonitorSnapshot monitor, MonitorStatus status, CheckResultMessage result,
			long fails) {
		if (result.success()) {
			if (status == MonitorStatus.UNKNOWN) {
				this.transitioner.markFirstUp(monitor, result);
				return MonitorStatus.UP;
			}
			if (status == MonitorStatus.DOWN) {
				announce(this.transitioner.markRecovered(monitor, result));
				return MonitorStatus.UP;
			}
			return status;
		}
		if (status != MonitorStatus.DOWN && fails >= this.properties.failureThreshold()) {
			announce(this.transitioner.markDown(monitor, result));
			return MonitorStatus.DOWN;
		}
		return status;
	}

	/** 상태 변경은 드문 일이라 건마다 INFO 1줄 */
	private void announce(MonitorStatusChangedMessage event) {
		if (event == null) {
			return; // 다른 앱(또는 스레드)이 먼저 바꿈
		}
		this.stats.recordStatusChange();
		log.info("monitor {} {} → {}{}", event.monitorId(), event.previousStatus(), event.currentStatus(),
				(event.failureReason() != null) ? " (" + event.failureReason() + ")"
						: (event.downtimeSeconds() != null) ? " (장애 " + event.downtimeSeconds() + "초)" : "");
	}

	private void warnPingUnavailable(MonitorSnapshot monitor) {
		Instant now = this.clock.instant();
		Instant last = this.pingWarnedAt.get(monitor.id());
		if (last == null || !now.isBefore(last.plus(this.properties.pingUnavailableWarnInterval()))) {
			this.pingWarnedAt.put(monitor.id(), now);
			log.warn("monitor {} PING을 보낼 수 없어(PING_UNAVAILABLE) 상태 판정에서 빼는 중 — 서버의 ping 명령·권한을 확인하세요",
					monitor.id());
		}
	}

}
