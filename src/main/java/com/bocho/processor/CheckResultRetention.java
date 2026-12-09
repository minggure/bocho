package com.bocho.processor;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.bocho.schedule.RedisLock;

/**
 * 30일(bocho.processor.retention-days) 지난 확인 기록 삭제. 하루 한 번(retention-cron).
 * <ul>
 * <li>한 번에 다 지우지 않고 1000행씩 나눠 지운다 → 큰 DELETE 하나가 테이블을 오래 잠그지 않게</li>
 * <li>앱 여러 대: Redis 락으로 한 대만 실행 (지우는 일이라 겹쳐도 결과는 같지만 헛일을 줄인다)</li>
 * <li>장애 이력(incident)은 지우지 않는다</li>
 * </ul>
 */
@Component
class CheckResultRetention {

	static final String LOCK_KEY = "bocho:lock:retention";

	private static final Logger log = LoggerFactory.getLogger(CheckResultRetention.class);

	private final JdbcTemplate jdbc;

	private final RedisLock lock;

	private final ProcessorProperties properties;

	private final Clock clock;

	CheckResultRetention(JdbcTemplate jdbc, RedisLock lock, ProcessorProperties properties, Clock clock) {
		this.jdbc = jdbc;
		this.lock = lock;
		this.properties = properties;
		this.clock = clock;
	}

	@Scheduled(cron = "${bocho.processor.retention-cron:0 30 3 * * *}")
	void scheduled() {
		if (!this.properties.enabled()) {
			return;
		}
		Optional<String> token;
		try {
			token = this.lock.tryAcquire(LOCK_KEY, Duration.ofMinutes(30));
		}
		catch (RuntimeException ex) {
			log.warn("기록 삭제 락을 얻지 못해 이번에는 건너뜀: {}", ex.toString());
			return;
		}
		if (token.isEmpty()) {
			return; // 다른 앱이 하는 중
		}
		try {
			purge();
		}
		finally {
			this.lock.release(LOCK_KEY, token.get());
		}
	}

	/** @return 지운 행 수 */
	int purge() {
		LocalDateTime cutoff = LocalDateTime.now(this.clock).minusDays(this.properties.retentionDays());
		int chunk = Math.max(1, this.properties.retentionChunkSize());
		int total = 0;
		int deleted;
		do {
			deleted = this.jdbc.update("DELETE FROM check_result WHERE checked_at < ? ORDER BY checked_at LIMIT " + chunk,
					cutoff);
			total += deleted;
		}
		while (deleted == chunk);
		log.info("확인 기록 {}건 삭제 ({} 이전, 보관 {}일)", total, cutoff, this.properties.retentionDays());
		return total;
	}

}
