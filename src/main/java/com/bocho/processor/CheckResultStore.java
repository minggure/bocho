package com.bocho.processor;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.bocho.check.message.CheckResultMessage;
import com.bocho.monitor.MonitorStatus;

/**
 * 확인 기록 저장 (JDBC). 여러 건을 <b>SQL 한 문장</b>으로 넣는다:
 * {@code INSERT IGNORE INTO check_result (...) VALUES (...), (...), ...}
 * <ul>
 * <li>IGNORE: request_id가 이미 있으면(같은 보고서 중복) 그 행만 건너뛴다. 모니터가 방금 지워져 FK가 깨지는 행도 건너뛴다</li>
 * <li>마지막 확인 시각(last_checked_at)도 모니터별로 한 문장에 갱신</li>
 * </ul>
 */
@Component
class CheckResultStore {

	/** 한 문장에 넣는 최대 행 수 (MySQL 패킷·자리표시자 수 한도에 여유 있게) */
	static final int MAX_ROWS_PER_INSERT = 500;

	private static final String INSERT_PREFIX = "INSERT IGNORE INTO check_result (monitor_id, request_id, success, "
			+ "status_code, response_time_ms, failure_reason, error_message, scheduled_at, checked_at, created_at) VALUES ";

	private static final String INSERT_ROW = "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

	private final JdbcTemplate jdbc;

	private final Clock clock;

	CheckResultStore(JdbcTemplate jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** 판정에 필요한 모니터 정보. 없는(삭제된) id는 결과에 없다 */
	Map<Long, MonitorSnapshot> loadMonitors(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		Map<Long, MonitorSnapshot> monitors = new HashMap<>();
		this.jdbc.query("SELECT id, name, enabled, status FROM monitor WHERE id IN (" + placeholders(ids.size()) + ")",
				rs -> {
					monitors.put(rs.getLong("id"), new MonitorSnapshot(rs.getLong("id"), rs.getString("name"),
							rs.getBoolean("enabled"), MonitorStatus.valueOf(rs.getString("status"))));
				}, ids.toArray());
		return monitors;
	}

	/**
	 * 기록 저장 + 마지막 확인 시각 갱신 (한 트랜잭션).
	 * @return 실제로 새로 저장된 행 수 (나머지는 중복 또는 방금 삭제된 모니터)
	 */
	@Transactional
	public int save(List<CheckResultMessage> results) {
		if (results.isEmpty()) {
			return 0;
		}
		// 모니터 행을 먼저 잠근다(배타 잠금). INSERT의 FK 검사가 먼저 공유 잠금을 잡고 나중에 UPDATE로 올리면,
		// 같은 모니터를 동시에 처리하는 두 트랜잭션이 서로를 기다리는 교착(데드락)이 생길 수 있다
		updateLastChecked(results);
		int inserted = 0;
		LocalDateTime now = LocalDateTime.now(this.clock);
		for (int from = 0; from < results.size(); from += MAX_ROWS_PER_INSERT) {
			List<CheckResultMessage> chunk = results.subList(from, Math.min(results.size(), from + MAX_ROWS_PER_INSERT));
			List<Object> args = new ArrayList<>(chunk.size() * 10);
			for (CheckResultMessage r : chunk) {
				args.add(r.monitorId());
				args.add(r.requestId());
				args.add(r.success());
				args.add(r.statusCode());
				args.add(r.responseTimeMs());
				args.add((r.failureReason() != null) ? r.failureReason().name() : null);
				args.add(r.errorMessage());
				args.add(toLocal(r.scheduledAt()));
				args.add(toLocal(r.checkedAt()));
				args.add(now);
			}
			inserted += this.jdbc.update(INSERT_PREFIX + String.join(", ", Collections.nCopies(chunk.size(), INSERT_ROW)),
					args.toArray());
		}
		return inserted;
	}

	/** 모니터별 가장 늦은 확인 시각으로 last_checked_at을 올린다 (이미 더 늦은 값이면 그대로) — 한 문장 */
	private void updateLastChecked(List<CheckResultMessage> results) {
		Map<Long, LocalDateTime> latest = new HashMap<>();
		for (CheckResultMessage r : results) {
			latest.merge(r.monitorId(), toLocal(r.checkedAt()), (a, b) -> a.isAfter(b) ? a : b);
		}
		List<Object> args = new ArrayList<>();
		List<String> rows = new ArrayList<>();
		latest.forEach((id, at) -> {
			rows.add(rows.isEmpty() ? "SELECT ? AS id, ? AS at" : "SELECT ?, ?");
			args.add(id);
			args.add(at);
		});
		this.jdbc.update("UPDATE monitor m JOIN (" + String.join(" UNION ALL ", rows) + ") x ON m.id = x.id "
				+ "SET m.last_checked_at = GREATEST(COALESCE(m.last_checked_at, x.at), x.at)", args.toArray());
	}

	LocalDateTime toLocal(OffsetDateTime time) {
		return time.atZoneSameInstant(this.clock.getZone()).toLocalDateTime();
	}

	private static String placeholders(int count) {
		return String.join(", ", Collections.nCopies(count, "?"));
	}

	record MonitorSnapshot(long id, String name, boolean enabled, MonitorStatus status) {
	}

}
