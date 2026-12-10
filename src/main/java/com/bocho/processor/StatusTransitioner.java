package com.bocho.processor;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.bocho.check.message.CheckResultMessage;
import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.monitor.MonitorChangedEvent;
import com.bocho.monitor.MonitorStatus;

import tools.jackson.databind.json.JsonMapper;

/**
 * 상태 전이를 DB에 반영한다. 메서드 하나 = 트랜잭션 하나:
 * <b>모니터 상태 변경 + 장애 이력 + 아웃박스(보낼 이벤트)</b>가 함께 저장되거나 함께 취소된다.
 * <p>
 * "정확히 한 번"의 핵심은 <b>모니터 행 잠금 + 다시 확인</b>이다.
 * <ul>
 * <li>DOWN: {@code SELECT status ... FOR UPDATE}로 모니터 행을 잠그고 지금 상태를 다시 읽는다. 이미 DOWN이면 아무것도 안 함</li>
 * <li>복구·첫 UP: {@code UPDATE ... WHERE status = 'DOWN'}(또는 'UNKNOWN')처럼 조건을 건 UPDATE. 바뀐 행이 0이면 아무것도 안 함</li>
 * </ul>
 * 앱 두 대가 동시에 같은 전이를 시도해도 MySQL이 같은 행을 차례로 처리하므로, 먼저 한 쪽만 장애를 열고 이벤트를 만든다.
 * 장애 이력 테이블의 UNIQUE(monitor_id, is_open)가 "열린 장애 최대 1개"를 한 번 더 막는다.
 */
@Component
class StatusTransitioner {

	private final JdbcTemplate jdbc;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	private final ApplicationEventPublisher eventPublisher;

	StatusTransitioner(JdbcTemplate jdbc, JsonMapper jsonMapper, Clock clock, ApplicationEventPublisher eventPublisher) {
		this.jdbc = jdbc;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
		this.eventPublisher = eventPublisher;
	}

	/**
	 * UNKNOWN·UP → DOWN. 장애를 열고 이벤트를 아웃박스에 넣는다.
	 * @return 보낼 이벤트, 이미 DOWN이었거나(다른 앱이 먼저 바꿈) 모니터가 없거나 정지 중이면 null
	 */
	@Transactional
	public MonitorStatusChangedMessage markDown(CheckResultStore.MonitorSnapshot monitor, CheckResultMessage result) {
		LocalDateTime at = toLocal(result);
		MonitorStatus previous = this.jdbc.query(
				"SELECT status FROM monitor WHERE id = ? AND enabled = TRUE FOR UPDATE",
				(rs, n) -> MonitorStatus.valueOf(rs.getString(1)), monitor.id()).stream().findFirst().orElse(null);
		if (previous == null || previous == MonitorStatus.DOWN) {
			return null;
		}
		this.jdbc.update("UPDATE monitor SET status = 'DOWN', status_changed_at = ? WHERE id = ?", at, monitor.id());
		String reason = (result.failureReason() != null) ? result.failureReason().name() : null;
		long incidentId = insertIncident(monitor.id(), at, reason, result.errorMessage());
		MonitorStatusChangedMessage event = new MonitorStatusChangedMessage(UUID.randomUUID().toString(), monitor.id(),
				monitor.name(), previous, MonitorStatus.DOWN, result.failureReason(), result.errorMessage(), incidentId,
				changedAt(result), null);
		insertOutbox(event);
		changed(monitor.id());
		return event;
	}

	/**
	 * DOWN → UP (복구). 열린 장애를 닫고 지속 시간을 넣은 이벤트를 아웃박스에 넣는다.
	 * @return 보낼 이벤트, 이미 DOWN이 아니면 null
	 */
	@Transactional
	public MonitorStatusChangedMessage markRecovered(CheckResultStore.MonitorSnapshot monitor,
			CheckResultMessage result) {
		LocalDateTime at = toLocal(result);
		int changed = this.jdbc.update(
				"UPDATE monitor SET status = 'UP', status_changed_at = ? WHERE id = ? AND status = 'DOWN' AND enabled = TRUE",
				at, monitor.id());
		if (changed == 0) {
			return null;
		}
		List<Object[]> open = this.jdbc.query(
				"SELECT id, started_at FROM incident WHERE monitor_id = ? AND ended_at IS NULL FOR UPDATE",
				(rs, n) -> new Object[] { rs.getLong(1), rs.getObject(2, LocalDateTime.class) }, monitor.id());
		Long incidentId = null;
		Long downtimeSeconds = null;
		if (!open.isEmpty()) {
			incidentId = (Long) open.get(0)[0];
			LocalDateTime startedAt = (LocalDateTime) open.get(0)[1];
			this.jdbc.update("UPDATE incident SET ended_at = ? WHERE id = ?", at, incidentId);
			downtimeSeconds = Math.max(0, Duration.between(startedAt, at).toSeconds());
		}
		MonitorStatusChangedMessage event = new MonitorStatusChangedMessage(UUID.randomUUID().toString(), monitor.id(),
				monitor.name(), MonitorStatus.DOWN, MonitorStatus.UP, null, null, incidentId, changedAt(result),
				downtimeSeconds);
		insertOutbox(event);
		changed(monitor.id());
		return event;
	}

	/**
	 * UNKNOWN → UP (첫 확인 성공). 알림 대상이 아니라 이벤트를 만들지 않는다.
	 * @return 바꿨으면 true
	 */
	@Transactional
	public boolean markFirstUp(CheckResultStore.MonitorSnapshot monitor, CheckResultMessage result) {
		boolean updated = this.jdbc.update(
				"UPDATE monitor SET status = 'UP', status_changed_at = ? WHERE id = ? AND status = 'UNKNOWN' AND enabled = TRUE",
				toLocal(result), monitor.id()) > 0;
		if (updated) {
			changed(monitor.id());
		}
		return updated;
	}

	/** 대시보드 캐시를 지우라는 신호. 받는 쪽이 커밋 뒤에 처리하므로 롤백되면 아무 일도 없다 */
	private void changed(long monitorId) {
		this.eventPublisher.publishEvent(new MonitorChangedEvent(monitorId));
	}

	private long insertIncident(long monitorId, LocalDateTime startedAt, String reason, String errorMessage) {
		KeyHolder keys = new GeneratedKeyHolder();
		this.jdbc.update(connection -> {
			PreparedStatement ps = connection.prepareStatement(
					"INSERT INTO incident (monitor_id, started_at, failure_reason, error_message) VALUES (?, ?, ?, ?)",
					Statement.RETURN_GENERATED_KEYS);
			ps.setLong(1, monitorId);
			ps.setObject(2, startedAt);
			ps.setString(3, reason);
			ps.setString(4, errorMessage);
			return ps;
		}, keys);
		return keys.getKey().longValue();
	}

	private void insertOutbox(MonitorStatusChangedMessage event) {
		this.jdbc.update(
				"INSERT INTO status_event_outbox (event_id, monitor_id, payload, created_at) VALUES (?, ?, ?, ?)",
				event.eventId(), event.monitorId(), this.jsonMapper.writeValueAsString(event),
				LocalDateTime.now(this.clock));
	}

	/** 워커는 확인 시각을 UTC("Z")로 보낸다. 이벤트에는 앱 시간대(한국 +09:00)로 바꿔 넣는다 — 알림 문구에 그대로 쓰기 쉽게 */
	private OffsetDateTime changedAt(CheckResultMessage result) {
		return result.checkedAt().atZoneSameInstant(this.clock.getZone()).toOffsetDateTime();
	}

	private LocalDateTime toLocal(CheckResultMessage result) {
		return result.checkedAt().atZoneSameInstant(this.clock.getZone()).toLocalDateTime();
	}

}
