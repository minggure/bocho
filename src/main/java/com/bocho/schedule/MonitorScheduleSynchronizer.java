package com.bocho.schedule;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.bocho.monitor.MonitorScheduleEvent;

/**
 * 모니터 변경 이벤트를 받아 Redis 스케줄에 반영한다.
 * {@code AFTER_COMMIT}: DB 트랜잭션이 <b>커밋된 뒤에만</b> 실행된다. 롤백되면 실행되지 않으므로
 * "DB에는 없는데 스케줄에만 있는" 상태가 생기지 않는다.
 */
@Component
public class MonitorScheduleSynchronizer {

	private static final Logger log = LoggerFactory.getLogger(MonitorScheduleSynchronizer.class);

	private final MonitorScheduleStore scheduleStore;

	private final Clock clock;

	public MonitorScheduleSynchronizer(MonitorScheduleStore scheduleStore, Clock clock) {
		this.scheduleStore = scheduleStore;
		this.clock = clock;
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void on(MonitorScheduleEvent event) {
		try {
			long now = this.clock.millis();
			switch (event.action()) {
				case SCHEDULE_NOW -> this.scheduleStore.schedule(event.monitorId(), now);
				case RESCHEDULE -> this.scheduleStore.schedule(event.monitorId(), now + event.intervalSeconds() * 1000L);
				case REMOVE -> this.scheduleStore.remove(event.monitorId());
			}
		}
		catch (RuntimeException ex) {
			// DB는 이미 커밋됨. Redis 반영만 실패한 경우 API 응답은 성공으로 두고, 앱 재시작 시 재구성으로 맞춘다
			log.warn("스케줄 반영 실패 (monitorId={}, action={}): {}", event.monitorId(), event.action(), ex.toString());
		}
	}

}
