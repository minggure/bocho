package com.bocho.notifier;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.monitor.MonitorStatus;
import com.bocho.notifier.NotificationStore.Kind;
import com.bocho.notifier.NotificationStore.MonitorTarget;
import com.bocho.notifier.NotificationStore.Status;

/**
 * 알림 접수. 상태 변경 통보 하나를 받아 <b>보낼 알림함(notification, PENDING)에 넣기만</b> 하고 바로 끝낸다.
 * 디스코드로 보내고 다시 보내는 일은 {@link NotificationDispatcher}가 한다 → Kafka 컨슈머는 기다리지 않는다.
 * <ol>
 * <li>이미 받은 통보(eventId)면 끝 — 같은 통보가 두 번 와도 알림은 한 번</li>
 * <li>너무 오래된 통보(기본 1시간)면 보내지 않음 (SKIPPED)</li>
 * <li>모니터가 지워졌으면 끝, Webhook이 비었으면 SKIPPED</li>
 * <li>PENDING으로 넣음 (원본 통보 JSON 포함)</li>
 * </ol>
 */
@Component
class StatusChangeNotifier {

	private static final Logger log = LoggerFactory.getLogger(StatusChangeNotifier.class);

	private final NotificationStore store;

	private final NotifierProperties properties;

	private final Clock clock;

	StatusChangeNotifier(NotificationStore store, NotifierProperties properties, Clock clock) {
		this.store = store;
		this.properties = properties;
		this.clock = clock;
	}

	void accept(MonitorStatusChangedMessage event, String originalJson) {
		Kind kind = (event.currentStatus() == MonitorStatus.DOWN) ? Kind.DOWN : Kind.RECOVERY;
		long monitorId = event.monitorId();
		Optional<String> done = this.store.findStatus(event.eventId());
		if (done.isPresent()) {
			log.info("알림 중복 건너뜀 monitor {} {} (이미 {}, eventId={})", monitorId, kind, done.get(), event.eventId());
			return;
		}
		OffsetDateTime oldest = OffsetDateTime.now(this.clock).minus(this.properties.maxAge());
		if (event.changedAt().isBefore(oldest)) {
			String changedAt = event.changedAt().atZoneSameInstant(this.clock.getZone()).toOffsetDateTime().toString();
			skip(event, kind, "오래된 통보 (" + changedAt + ", 기준 " + this.properties.maxAge().toMinutes() + "분)");
			return;
		}
		Optional<MonitorTarget> monitor = this.store.findMonitor(monitorId);
		if (monitor.isEmpty()) {
			log.info("알림 건너뜀 monitor {} {} (모니터가 삭제됨)", monitorId, kind);
			return; // 기록할 모니터가 없음 (기록은 모니터 삭제 때 함께 지워진다)
		}
		if (monitor.get().webhookUrl() == null || monitor.get().webhookUrl().isBlank()) {
			skip(event, kind, "Webhook 없음");
			return;
		}
		if (this.store.enqueue(event.eventId(), monitorId, event.incidentId(), kind, originalJson)) {
			log.debug("알림 접수 monitor {} {} (eventId={})", monitorId, kind, event.eventId());
		}
	}

	private void skip(MonitorStatusChangedMessage event, Kind kind, String why) {
		this.store.recordFinal(event.eventId(), event.monitorId(), event.incidentId(), kind, Status.SKIPPED, 0, why);
		log.info("알림 SKIPPED monitor {} {} ({})", event.monitorId(), kind, why);
	}

}
