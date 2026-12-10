package com.bocho.query;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 조회 API의 SQL (JDBC, 읽기만). 모든 조회는 인덱스를 탄다 — V5 마이그레이션과 02_구현.md의 EXPLAIN 참고.
 * <p>
 * 대시보드는 모니터 수와 상관없이 <b>SELECT 5번</b>으로 끝난다(N+1 없음):
 * 모니터 전체 1번, 마지막 확인 1번, 장애 1번, 정지 1번, FAILED 알림 수 1번. 모니터별 가동률은 자바에서 계산한다.
 */
@Component
class QueryStore {

	private final JdbcTemplate jdbc;

	QueryStore(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	// ---------- 모니터 ----------

	record MonitorRow(long id, String name, String type, String target, String status, boolean enabled,
			boolean hasWebhook, LocalDateTime lastCheckedAt, LocalDateTime createdAt) {
	}

	List<MonitorRow> findAllMonitors() {
		return this.jdbc.query("""
				SELECT id, name, type, target, status, enabled, discord_webhook_url IS NOT NULL AS has_webhook,
				       last_checked_at, created_at
				FROM monitor ORDER BY id""", QueryStore::monitorRow);
	}

	Optional<MonitorRow> findMonitor(long id) {
		return this.jdbc.query("""
				SELECT id, name, type, target, status, enabled, discord_webhook_url IS NOT NULL AS has_webhook,
				       last_checked_at, created_at
				FROM monitor WHERE id = ?""", QueryStore::monitorRow, id).stream().findFirst();
	}

	private static MonitorRow monitorRow(ResultSet rs, int n) throws SQLException {
		return new MonitorRow(rs.getLong("id"), rs.getString("name"), rs.getString("type"), rs.getString("target"),
				rs.getString("status"), rs.getBoolean("enabled"), rs.getBoolean("has_webhook"),
				rs.getObject("last_checked_at", LocalDateTime.class), rs.getObject("created_at", LocalDateTime.class));
	}

	record LastCheck(long responseTimeMs, boolean success) {
	}

	/**
	 * 모니터별 마지막 확인 결과. monitor.last_checked_at과 같은 시각의 기록을 (monitor_id, checked_at) 인덱스로 바로 찾는다.
	 * (30일이 지나 기록이 지워졌으면 결과에 없다)
	 */
	Map<Long, LastCheck> findLastChecks() {
		Map<Long, LastCheck> result = new HashMap<>();
		this.jdbc.query("""
				SELECT c.monitor_id, c.response_time_ms, c.success
				FROM monitor m
				JOIN check_result c ON c.monitor_id = m.id AND c.checked_at = m.last_checked_at""",
				rs -> {
					result.putIfAbsent(rs.getLong(1), new LastCheck(rs.getLong(2), rs.getBoolean(3)));
				});
		return result;
	}

	// ---------- 장애·정지 구간 (가동률) ----------

	record SpanRow(long monitorId, LocalDateTime start, LocalDateTime end) {
	}

	/**
	 * [from, now]와 겹치는 장애: 아직 진행 중이거나, from 뒤에 끝났고 now 전에 시작한 것.
	 * monitorId = null이면 모든 모니터 (대시보드). {@code ended_at IS NULL OR ended_at > ?}는 ended_at 인덱스 하나의 두 범위로 읽는다.
	 */
	List<SpanRow> findIncidentSpans(Long monitorId, LocalDateTime from, LocalDateTime now) {
		return spans("SELECT monitor_id, started_at, ended_at FROM incident", "started_at", "ended_at", monitorId,
				from, now);
	}

	/** [from, now]와 겹치는 정지 기간. monitorId = null이면 모든 모니터 */
	List<SpanRow> findPauseSpans(Long monitorId, LocalDateTime from, LocalDateTime now) {
		return spans("SELECT monitor_id, paused_at, resumed_at FROM monitor_pause", "paused_at", "resumed_at",
				monitorId, from, now);
	}

	private List<SpanRow> spans(String select, String startColumn, String endColumn, Long monitorId,
			LocalDateTime from, LocalDateTime now) {
		List<Object> args = new ArrayList<>();
		StringBuilder sql = new StringBuilder(select).append(" WHERE ");
		if (monitorId != null) {
			sql.append("monitor_id = ? AND ");
			args.add(monitorId);
		}
		// 진행 중(end IS NULL)은 시작 시각과 상관없이 항상 가져온다: 다른 서버 시계가 조금 빨라 시작이 "지금"보다 늦게 찍혀도
		// 대시보드의 "진행 중 장애"에서 빠지지 않게. 계산할 때 기간 밖 부분은 잘라낸다
		sql.append("(")
			.append(endColumn)
			.append(" IS NULL OR ")
			.append(endColumn)
			.append(" > ?) AND (")
			.append(endColumn)
			.append(" IS NULL OR ")
			.append(startColumn)
			.append(" < ?)");
		args.add(from);
		args.add(now);
		return this.jdbc.query(sql.toString(), (rs, n) -> new SpanRow(rs.getLong(1),
				rs.getObject(2, LocalDateTime.class), rs.getObject(3, LocalDateTime.class)), args.toArray());
	}

	/** 끝내 보내지 못한 알림 수. (status, monitor_id, id) 인덱스만 읽는다 */
	long countFailedNotifications() {
		Long count = this.jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE status = 'FAILED'", Long.class);
		return (count != null) ? count : 0;
	}

	// ---------- 확인 기록 ----------

	record CheckRow(long id, LocalDateTime checkedAt, boolean success, Integer statusCode, long responseTimeMs,
			String failureReason, String errorMessage) {
	}

	/**
	 * 확인 기록 한 페이지 (최신순). 조건: from ≤ checked_at &lt; to (각각 없으면 제한 없음), success.
	 * <p>
	 * "늦은 조인": 먼저 인덱스만으로 그 페이지의 id만 고르고(안쪽 SELECT), 그 id의 행만 표에서 읽는다.
	 * 뒤쪽 페이지(OFFSET이 큼)에서도 건너뛰는 행을 표에서 읽지 않는다.
	 */
	List<CheckRow> findChecks(long monitorId, LocalDateTime from, LocalDateTime to, Boolean success, int limit,
			long offset) {
		List<Object> args = new ArrayList<>();
		String where = checkWhere(monitorId, from, to, success, args);
		args.add(limit);
		args.add(offset);
		return this.jdbc.query("""
				SELECT c.id, c.checked_at, c.success, c.status_code, c.response_time_ms, c.failure_reason, c.error_message
				FROM check_result c
				JOIN (SELECT id FROM check_result WHERE %s ORDER BY checked_at DESC LIMIT ? OFFSET ?) page
				  ON page.id = c.id
				ORDER BY c.checked_at DESC""".formatted(where),
				(rs, n) -> new CheckRow(rs.getLong(1), rs.getObject(2, LocalDateTime.class), rs.getBoolean(3),
						rs.getObject(4, Integer.class), rs.getLong(5), rs.getString(6), rs.getString(7)),
				args.toArray());
	}

	long countChecks(long monitorId, LocalDateTime from, LocalDateTime to, Boolean success) {
		List<Object> args = new ArrayList<>();
		String where = checkWhere(monitorId, from, to, success, args);
		Long count = this.jdbc.queryForObject("SELECT COUNT(*) FROM check_result WHERE " + where, Long.class,
				args.toArray());
		return (count != null) ? count : 0;
	}

	private static String checkWhere(long monitorId, LocalDateTime from, LocalDateTime to, Boolean success,
			List<Object> args) {
		StringBuilder where = new StringBuilder("monitor_id = ?");
		args.add(monitorId);
		if (from != null) {
			where.append(" AND checked_at >= ?");
			args.add(from);
		}
		if (to != null) {
			where.append(" AND checked_at < ?");
			args.add(to);
		}
		if (success != null) {
			where.append(" AND success = ?");
			args.add(success);
		}
		return where.toString();
	}

	// ---------- 응답 시간 구간 ----------

	record BucketRow(long index, Long avgMs, Long maxMs, long checks, long failures) {
	}

	/**
	 * origin부터 bucketSeconds 간격으로 나눈 구간별 집계 (확인이 있는 구간만). DB가 묶어서 구간 수만큼만 돌려준다.
	 * 평균·최대 응답 시간은 <b>성공한 확인만</b> (실패는 시간 초과까지 기다린 시간이라 섞으면 그래프가 튄다).
	 * (monitor_id, checked_at, success, response_time_ms) 인덱스만 읽는다.
	 */
	List<BucketRow> findResponseTimeBuckets(long monitorId, LocalDateTime origin, LocalDateTime now,
			long bucketSeconds) {
		return this.jdbc.query("""
				SELECT TIMESTAMPDIFF(SECOND, ?, checked_at) DIV ? AS bucket,
				       ROUND(AVG(CASE WHEN success THEN response_time_ms END)) AS avg_ms,
				       MAX(CASE WHEN success THEN response_time_ms END) AS max_ms,
				       COUNT(*) AS checks,
				       SUM(CASE WHEN success THEN 0 ELSE 1 END) AS failures
				FROM check_result
				WHERE monitor_id = ? AND checked_at >= ? AND checked_at <= ?
				GROUP BY bucket
				ORDER BY bucket""",
				(rs, n) -> new BucketRow(rs.getLong(1), longOrNull(rs.getBigDecimal(2)), longOrNull(rs.getBigDecimal(3)),
						rs.getLong(4), rs.getLong(5)),
				origin, bucketSeconds, monitorId, origin, now);
	}

	private static Long longOrNull(BigDecimal value) {
		return (value != null) ? value.longValue() : null;
	}

	// ---------- 장애 이력 ----------

	record IncidentRow(long id, long monitorId, String monitorName, LocalDateTime startedAt, LocalDateTime endedAt,
			String failureReason, String errorMessage) {
	}

	/**
	 * 장애 이력 한 페이지 (시작 최신순). monitorId = null이면 전체, openOnly면 진행 중만.
	 */
	List<IncidentRow> findIncidents(Long monitorId, Boolean open, int limit, long offset) {
		List<Object> args = new ArrayList<>();
		String where = incidentWhere(monitorId, open, args);
		args.add(limit);
		args.add(offset);
		return this.jdbc.query("""
				SELECT i.id, i.monitor_id, m.name, i.started_at, i.ended_at, i.failure_reason, i.error_message
				FROM incident i JOIN monitor m ON m.id = i.monitor_id
				%s
				ORDER BY i.started_at DESC, i.id DESC
				LIMIT ? OFFSET ?""".formatted(where),
				(rs, n) -> new IncidentRow(rs.getLong(1), rs.getLong(2), rs.getString(3),
						rs.getObject(4, LocalDateTime.class), rs.getObject(5, LocalDateTime.class), rs.getString(6),
						rs.getString(7)),
				args.toArray());
	}

	long countIncidents(Long monitorId, Boolean open) {
		List<Object> args = new ArrayList<>();
		String where = incidentWhere(monitorId, open, args);
		Long count = this.jdbc.queryForObject("SELECT COUNT(*) FROM incident i " + where, Long.class, args.toArray());
		return (count != null) ? count : 0;
	}

	/** open: true = 진행 중만, false = 끝난 것만, null = 전부 */
	private static String incidentWhere(Long monitorId, Boolean open, List<Object> args) {
		List<String> conditions = new ArrayList<>();
		if (monitorId != null) {
			conditions.add("i.monitor_id = ?");
			args.add(monitorId);
		}
		if (open != null) {
			conditions.add(open ? "i.ended_at IS NULL" : "i.ended_at IS NOT NULL");
		}
		return conditions.isEmpty() ? "" : "WHERE " + String.join(" AND ", conditions);
	}

}
