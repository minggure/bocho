package com.bocho.notifier;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 알림 기록(notification) = <b>보낼 알림함</b>. 컨슈머가 PENDING으로 넣고, 발송기가 꺼내 보낸 뒤 SENT/FAILED로 바꾼다.
 */
@Component
class NotificationStore {

	private final JdbcTemplate jdbc;

	private final Clock clock;

	NotificationStore(JdbcTemplate jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** 이 통보를 이미 받았는지 (PENDING·SENT·FAILED·SKIPPED 중 하나로 있으면 그 상태) */
	Optional<String> findStatus(String eventId) {
		return this.jdbc.query("SELECT status FROM notification WHERE event_id = ?", (rs, n) -> rs.getString(1), eventId)
			.stream()
			.findFirst();
	}

	/** 보내는 시점의 모니터 정보. 삭제됐으면 빈 값. Webhook은 그사이 바뀌었으면 새 값 */
	Optional<MonitorTarget> findMonitor(long monitorId) {
		return this.jdbc
			.query("SELECT name, type, target, discord_webhook_url FROM monitor WHERE id = ?",
					(rs, n) -> new MonitorTarget(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)),
					monitorId)
			.stream()
			.findFirst();
	}

	/**
	 * 보낼 알림함에 넣는다 (PENDING, 지금 바로 보낼 차례).
	 * IGNORE: 같은 event_id가 이미 있거나(중복 통보) 모니터가 방금 지워졌으면 건너뛴다.
	 * @return 새로 넣었으면 true
	 */
	boolean enqueue(String eventId, long monitorId, Long incidentId, Kind kind, String payload) {
		LocalDateTime now = now();
		return this.jdbc.update("""
				INSERT IGNORE INTO notification
				    (event_id, monitor_id, incident_id, kind, status, attempts, payload, next_attempt_at, created_at)
				VALUES (?, ?, ?, ?, 'PENDING', 0, ?, ?, ?)""", eventId, monitorId, incidentId, kind.name(), payload, now,
				now) > 0;
	}

	/** 보내지 않고 끝난 기록 (SKIPPED) 또는 테스트 알림 결과 */
	void recordFinal(String eventId, long monitorId, Long incidentId, Kind kind, Status status, int attempts,
			String error) {
		LocalDateTime now = now();
		this.jdbc.update("""
				INSERT IGNORE INTO notification
				    (event_id, monitor_id, incident_id, kind, status, attempts, last_error, created_at, sent_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", eventId, monitorId, incidentId, kind.name(), status.name(),
				attempts, cut(error), now, (status == Status.SENT) ? now : null);
	}

	/**
	 * 지금 보낼 차례인 알림: 모니터마다 <b>가장 오래된 PENDING 한 건</b>(맨 앞)만, 그중 다음 시도 시각이 지났고 아무도 맡지 않은 것.
	 * 맨 앞이 재시도 대기 중이면 그 모니터의 다음 알림은 고르지 않는다 → 장애 → 복구 순서 유지.
	 * @param dbNow DB 시계의 지금({@link com.bocho.common.time.DbClock}) — 앱마다 시계가 달라도 같은 기준으로 비교
	 */
	List<Pending> findDue(LocalDateTime dbNow, int limit) {
		LocalDateTime now = dbNow;
		return this.jdbc.query("""
				SELECT n.id, n.event_id, n.monitor_id, n.incident_id, n.kind, n.attempts, n.payload, n.created_at
				FROM notification n
				JOIN (SELECT monitor_id, MIN(id) AS id FROM notification WHERE status = 'PENDING' GROUP BY monitor_id) head
				  ON head.id = n.id
				WHERE n.next_attempt_at <= ? AND (n.claimed_until IS NULL OR n.claimed_until <= ?)
				ORDER BY n.id
				LIMIT ?""",
				(rs, i) -> new Pending(rs.getLong(1), rs.getString(2), rs.getLong(3),
						(Long) rs.getObject(4, Long.class), Kind.valueOf(rs.getString(5)), rs.getInt(6),
						rs.getString(7), rs.getObject(8, LocalDateTime.class)),
				now, now, limit);
	}

	/**
	 * 이 알림을 until까지 맡는다. 아직 PENDING이고, 보낼 시각이 됐고, 아무도 맡지 않았을 때만 성공 — 앱 2대가 같은 알림을 고르더라도
	 * MySQL이 같은 행 UPDATE를 차례로 실행하므로 한 대만 1행을 바꾸고, 다른 쪽은 0행 → 보내지 않는다.
	 * <p>
	 * 지금({@code dbNow})과 기한({@code until})은 <b>DB 시계</b> 기준이다. 앱 시계로 비교하면 시계가 20초 앞선 앱이
	 * 남이 맡은 알림(기한 30초)을 "기한 지남"으로 보고 다시 맡아 두 번 보낼 수 있다.
	 */
	boolean claim(long id, LocalDateTime dbNow, LocalDateTime until) {
		LocalDateTime now = dbNow;
		return this.jdbc.update("""
				UPDATE notification SET claimed_until = ?
				WHERE id = ? AND status = 'PENDING' AND next_attempt_at <= ?
				  AND (claimed_until IS NULL OR claimed_until <= ?)""", until, id, now, now) > 0;
	}

	void markSent(long id, int attempts) {
		LocalDateTime now = now();
		this.jdbc.update("""
				UPDATE notification SET status = 'SENT', attempts = ?, last_error = NULL, sent_at = ?,
				    next_attempt_at = NULL, claimed_until = NULL
				WHERE id = ?""", attempts, now, id);
	}

	void markFinished(long id, Status status, int attempts, String error) {
		this.jdbc.update("""
				UPDATE notification SET status = ?, attempts = ?, last_error = ?, next_attempt_at = NULL,
				    claimed_until = NULL
				WHERE id = ?""", status.name(), attempts, cut(error), id);
	}

	/** 다시 보낼 시각(DB 시계 기준)을 정하고 맡은 것을 놓는다 */
	void markRetry(long id, int attempts, String error, LocalDateTime nextAttemptAt) {
		this.jdbc.update("""
				UPDATE notification SET attempts = ?, last_error = ?, next_attempt_at = ?, claimed_until = NULL
				WHERE id = ?""", attempts, cut(error), nextAttemptAt, id);
	}

	long countPending() {
		Long count = this.jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE status = 'PENDING'",
				Long.class);
		return (count != null) ? count : 0;
	}

	private LocalDateTime now() {
		return LocalDateTime.now(this.clock);
	}

	private static String cut(String error) {
		return (error != null) ? DiscordMessages.cut(error, 300) : null;
	}

	record MonitorTarget(String name, String type, String target, String webhookUrl) {
	}

	record Pending(long id, String eventId, long monitorId, Long incidentId, Kind kind, int attempts, String payload,
			LocalDateTime createdAt) {
	}

	enum Kind {

		DOWN, RECOVERY, TEST

	}

	enum Status {

		PENDING, SENT, FAILED, SKIPPED

	}

}
