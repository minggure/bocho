package com.bocho.schedule;

import java.time.Clock;
import java.util.HashSet;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.bocho.monitor.MonitorRepository;

/**
 * 앱이 시작될 때 DB(정답)를 기준으로 Redis 스케줄을 맞춘다.
 * <ul>
 * <li>DB에서 enabled인데 스케줄에 없는 모니터 → 지금 시각으로 추가 (Redis가 비워져도 복구)</li>
 * <li>스케줄에 있는데 DB에 없거나 정지된 모니터 → 제거</li>
 * <li>둘 다 있는 모니터 → 기존 시각 유지</li>
 * </ul>
 */
@Component
public class ScheduleReconciler {

	private static final Logger log = LoggerFactory.getLogger(ScheduleReconciler.class);

	private final MonitorRepository monitorRepository;

	private final MonitorScheduleStore scheduleStore;

	private final Clock clock;

	public ScheduleReconciler(MonitorRepository monitorRepository, MonitorScheduleStore scheduleStore, Clock clock) {
		this.monitorRepository = monitorRepository;
		this.scheduleStore = scheduleStore;
		this.clock = clock;
	}

	@EventListener(ApplicationReadyEvent.class)
	public void onApplicationReady() {
		try {
			reconcile();
		}
		catch (RuntimeException ex) {
			// Redis가 잠시 안 될 때 앱 기동까지 막지는 않는다. 스케줄은 재시작 때 다시 맞춘다
			log.warn("스케줄 재구성 실패: {}", ex.toString());
		}
	}

	public ReconcileResult reconcile() {
		Set<Long> enabledIds = new HashSet<>(this.monitorRepository.findEnabledIds());
		Set<Long> scheduledIds = this.scheduleStore.allMonitorIds();
		long now = this.clock.millis();

		int added = 0;
		for (Long id : enabledIds) {
			if (!scheduledIds.contains(id) && this.scheduleStore.scheduleIfAbsent(id, now)) {
				added++;
			}
		}
		int removed = 0;
		for (Long id : scheduledIds) {
			if (!enabledIds.contains(id)) {
				this.scheduleStore.remove(id);
				removed++;
			}
		}
		log.info("스케줄 재구성: 활성 모니터 {}개, 추가 {}개, 제거 {}개", enabledIds.size(), added, removed);
		return new ReconcileResult(added, removed);
	}

	public record ReconcileResult(int added, int removed) {
	}

}
