package com.bocho.notifier;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 알림 기록(notification)과 보낼 곳(모니터의 Webhook) 조회.
 */
@Component
class NotificationStore {

	private final JdbcTemplate jdbc;

	private final Clock clock;

	NotificationStore(JdbcTemplate jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** 이 통보를 이미 처리했는지 (SENT·FAILED·SKIPPED 중 하나로 기록돼 있으면 그 상태) */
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
	 * 결과 기록. 같은 event_id가 이미 있으면 덮어쓴다.
	 * IGNORE: 그사이 모니터가 지워져 FK가 깨지면 오류 대신 건너뛴다(기록할 모니터가 없음).
	 */
	void record(String eventId, long monitorId, Long incidentId, Kind kind, Status status, int attempts,
			String error) {
		LocalDateTime now = LocalDateTime.now(this.clock);
		this.jdbc.update("""
				INSERT IGNORE INTO notification
				    (event_id, monitor_id, incident_id, kind, status, attempts, last_error, created_at, sent_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON DUPLICATE KEY UPDATE status = VALUES(status), attempts = VALUES(attempts),
				    last_error = VALUES(last_error), sent_at = VALUES(sent_at)""", eventId, monitorId, incidentId,
				kind.name(), status.name(), attempts, (error != null) ? DiscordMessages.cut(error, 300) : null, now,
				(status == Status.SENT) ? now : null);
	}

	record MonitorTarget(String name, String type, String target, String webhookUrl) {
	}

	enum Kind {

		DOWN, RECOVERY, TEST

	}

	enum Status {

		SENT, FAILED, SKIPPED

	}

}
