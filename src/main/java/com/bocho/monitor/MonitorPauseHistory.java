package com.bocho.monitor;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 정지 이력(monitor_pause) 기록. 가동률 계산에서 정지 기간을 빼기 위해 "언제부터 언제까지 정지였는지"를 남긴다.
 * {@link MonitorService}의 정지·재개와 <b>같은 트랜잭션</b>에서 불린다 (정지는 됐는데 이력이 없는 상태가 생기지 않게).
 */
@Component
class MonitorPauseHistory {

	private final JdbcTemplate jdbc;

	private final Clock clock;

	MonitorPauseHistory(JdbcTemplate jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/**
	 * 정지 기간을 연다. 이미 열린 정지가 있으면 아무것도 안 한다:
	 * UNIQUE(monitor_id, is_open) 때문에 두 번째 행은 들어가지 않고, IGNORE가 그 오류를 건너뛴다
	 * (정지 요청 두 개가 동시에 와도 행은 하나).
	 */
	void open(long monitorId) {
		this.jdbc.update("INSERT IGNORE INTO monitor_pause (monitor_id, paused_at) VALUES (?, ?)", monitorId,
				LocalDateTime.now(this.clock));
	}

	/** 열린 정지 기간을 닫는다. 없으면 아무것도 안 함 */
	void close(long monitorId) {
		this.jdbc.update("UPDATE monitor_pause SET resumed_at = ? WHERE monitor_id = ? AND resumed_at IS NULL",
				LocalDateTime.now(this.clock), monitorId);
	}

}
