package com.bocho.notifier;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.bocho.check.message.FailureReason;
import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.monitor.MonitorStatus;
import com.bocho.monitor.MonitorWebhookAddedEvent;
import com.bocho.notifier.NotificationStore.Kind;

import tools.jackson.databind.json.JsonMapper;

/**
 * <b>늦게 넣은 Webhook → 장애 알림 1번</b>. 알림은 원래 상태가 <b>바뀔 때만</b> 보낸다(같은 장애로 반복하지 않게).
 * 그런데 Webhook 없이 등록한 모니터가 DOWN이 된 뒤 주소를 넣으면, 이미 DOWN이라 바뀔 일이 없어 알림이 영영 오지 않는다.
 * 그래서 이 경우만 예외로 "장애 진행 중" 알림 1건을 보낼 알림함(PENDING)에 넣는다.
 * <ul>
 * <li>조건: 모니터가 활성이고 DOWN이며 열린 장애가 있음. 정지 중이면 보내지 않는다</li>
 * <li>{@code BEFORE_COMMIT}: 주소 변경과 <b>같은 트랜잭션</b>에 넣는다 → 주소가 저장되면 알림도 함께, 롤백되면 함께 취소</li>
 * <li>같은 장애로 아직 못 보낸(PENDING) 장애 알림이 있으면 넣지 않는다 — 발송기는 보낼 때 DB의 최신 주소를 읽으므로 그 한 건이 새 주소로 간다.
 * {@code FOR UPDATE}(잠금 읽기)로 다른 요청이 방금 커밋한 행까지 본다 → 두 요청이 거의 동시에 와도 1건</li>
 * </ul>
 * 메시지 형식은 보통 장애 알림과 같고(kind=DOWN, 새 eventId), {@code webhookRegisteredAt}이 있어 카드에 "알림 주소 등록 시점에 장애 진행 중"이 붙는다.
 */
@Component
class LateWebhookNotifier {

	private static final Logger log = LoggerFactory.getLogger(LateWebhookNotifier.class);

	private final JdbcTemplate jdbc;

	private final NotificationStore store;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	LateWebhookNotifier(JdbcTemplate jdbc, NotificationStore store, JsonMapper jsonMapper, Clock clock) {
		this.jdbc = jdbc;
		this.store = store;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	@TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
	void on(MonitorWebhookAddedEvent event) {
		long monitorId = event.monitorId();
		List<OpenIncident> open = this.jdbc.query("""
				SELECT m.name, i.id, i.started_at, i.failure_reason, i.error_message
				FROM monitor m JOIN incident i ON i.monitor_id = m.id AND i.ended_at IS NULL
				WHERE m.id = ? AND m.enabled = TRUE AND m.status = 'DOWN'""",
				(rs, n) -> new OpenIncident(rs.getString(1), rs.getLong(2), rs.getObject(3, LocalDateTime.class),
						rs.getString(4), rs.getString(5)),
				monitorId);
		if (open.isEmpty()) {
			return; // 장애 중이 아니거나 정지 중
		}
		OpenIncident incident = open.get(0);
		boolean pending = !this.jdbc.queryForList("""
				SELECT id FROM notification
				WHERE monitor_id = ? AND incident_id = ? AND kind = 'DOWN' AND status = 'PENDING' FOR UPDATE""",
				Long.class, monitorId, incident.id()).isEmpty();
		if (pending) {
			log.info("monitor {} Webhook 등록: 같은 장애의 장애 알림이 이미 보낼 알림함에 있어 새로 넣지 않음 (새 주소로 보냄)", monitorId);
			return;
		}
		MonitorStatusChangedMessage message = new MonitorStatusChangedMessage(UUID.randomUUID().toString(), monitorId,
				incident.name(), MonitorStatus.DOWN, MonitorStatus.DOWN, reason(incident.reason()),
				incident.errorMessage(), incident.id(), incident.startedAt().atZone(this.clock.getZone()).toOffsetDateTime(),
				null, OffsetDateTime.now(this.clock));
		this.store.enqueue(message.eventId(), monitorId, incident.id(), Kind.DOWN,
				this.jsonMapper.writeValueAsString(message));
		log.info("monitor {} 장애 중에 Webhook 등록 → \"장애 진행 중\" 알림 1건 접수 (장애 id {})", monitorId, incident.id());
	}

	private static FailureReason reason(String code) {
		if (code == null) {
			return null;
		}
		try {
			return FailureReason.valueOf(code);
		}
		catch (IllegalArgumentException ex) {
			return FailureReason.UNKNOWN;
		}
	}

	private record OpenIncident(String name, long id, LocalDateTime startedAt, String reason, String errorMessage) {
	}

}
