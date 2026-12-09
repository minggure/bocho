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
 * 알림(전령). 상태 변경 통보 하나를 받아:
 * <ol>
 * <li>이미 처리한 통보(eventId)면 끝 — 같은 통보가 두 번 와도 알림은 한 번</li>
 * <li>너무 오래된 통보(기본 1시간)면 보내지 않음 (SKIPPED)</li>
 * <li>모니터가 지워졌으면 끝, Webhook이 비었으면 SKIPPED</li>
 * <li>Webhook은 <b>지금 DB에서</b> 읽어 보낸다 → 재시도 규칙({@link DiscordSender})</li>
 * <li>성공 SENT / 끝내 실패 FAILED + DLQ</li>
 * </ol>
 * 기록은 보낸 <b>뒤에</b> 한다. 보낸 직후 기록 전에 앱이 죽으면 다시 보낼 수 있다(드문 중복) — 놓치는 것보다 낫다.
 */
@Component
class StatusChangeNotifier {

	private static final Logger log = LoggerFactory.getLogger(StatusChangeNotifier.class);

	private final NotificationStore store;

	private final DiscordMessages messages;

	private final DiscordSender sender;

	private final DeadLetterPublisher deadLetters;

	private final NotifierProperties properties;

	private final Clock clock;

	StatusChangeNotifier(NotificationStore store, DiscordMessages messages, DiscordSender sender,
			DeadLetterPublisher deadLetters, NotifierProperties properties, Clock clock) {
		this.store = store;
		this.messages = messages;
		this.sender = sender;
		this.deadLetters = deadLetters;
		this.properties = properties;
		this.clock = clock;
	}

	void handle(MonitorStatusChangedMessage event, String originalJson) throws InterruptedException {
		Kind kind = (event.currentStatus() == MonitorStatus.DOWN) ? Kind.DOWN : Kind.RECOVERY;
		long monitorId = event.monitorId();
		Optional<String> done = this.store.findStatus(event.eventId());
		if (done.isPresent()) {
			log.info("알림 중복 건너뜀 monitor {} {} (이미 {}, eventId={})", monitorId, kind, done.get(), event.eventId());
			return;
		}
		OffsetDateTime oldest = OffsetDateTime.now(this.clock).minus(this.properties.maxAge());
		if (event.changedAt().isBefore(oldest)) {
			skip(event, kind, "오래된 통보 (" + event.changedAt() + ", 기준 " + this.properties.maxAge() + ")");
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
		String json = (kind == Kind.DOWN) ? this.messages.down(event, monitor.get())
				: this.messages.recovery(event, monitor.get());
		DiscordSender.Delivery delivery = this.sender.send(monitor.get().webhookUrl(), json);
		if (delivery.success()) {
			this.store.record(event.eventId(), monitorId, event.incidentId(), kind, Status.SENT, delivery.attempts(),
					null);
			log.info("알림 SENT monitor {} {} (시도 {}회)", monitorId, kind, delivery.attempts());
			return;
		}
		this.store.record(event.eventId(), monitorId, event.incidentId(), kind, Status.FAILED, delivery.attempts(),
				delivery.error());
		log.warn("알림 FAILED monitor {} {} (시도 {}회): {} → DLQ에 보관", monitorId, kind, delivery.attempts(),
				delivery.error());
		this.deadLetters.publish(monitorId, originalJson, delivery.attempts(), delivery.httpStatus(), delivery.error());
	}

	private void skip(MonitorStatusChangedMessage event, Kind kind, String why) {
		this.store.record(event.eventId(), event.monitorId(), event.incidentId(), kind, Status.SKIPPED, 0, why);
		log.info("알림 SKIPPED monitor {} {} ({})", event.monitorId(), kind, why);
	}

}
