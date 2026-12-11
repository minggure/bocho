package com.bocho.common.time;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * <b>DB 시계</b>. 앱이 여러 대여도 모두 같은 DB를 보므로, "지금"을 DB에 물으면 앱마다 시계가 어긋나도 같은 값을 쓴다.
 * 알림 맡기(claim)·다음 시도 시각 비교처럼 <b>앱 사이에서 시각을 비교</b>하는 곳에 쓴다.
 * <p>
 * {@code UNIX_TIMESTAMP(NOW(6))}: DB의 지금(마이크로초까지)을 1970년부터 센 초로 받는다. DB 접속 시간대(UTC·한국)와 상관없이 같은 순간이라,
 * 앱 시간대({@link Clock#getZone()})의 날짜·시각으로 바꿔 DB의 다른 시각 칸(앱 시간대로 저장)과 비교할 수 있다.
 * 테스트는 이 빈을 바꿔 끼워 시간을 앞으로 돌린다.
 */
@Component
public class DbClock {

	private final JdbcTemplate jdbc;

	private final Clock clock;

	public DbClock(JdbcTemplate jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	public Instant instant() {
		BigDecimal seconds = this.jdbc.queryForObject("SELECT UNIX_TIMESTAMP(NOW(6))", BigDecimal.class);
		if (seconds == null) {
			throw new IllegalStateException("DB 시각을 읽지 못함");
		}
		long micros = seconds.movePointRight(6).longValue();
		return Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000L), Math.floorMod(micros, 1_000_000L) * 1000L);
	}

	/** DB의 지금을 앱 시간대의 날짜·시각으로 (DB의 DATETIME 칸과 같은 표기) */
	public LocalDateTime now() {
		return LocalDateTime.ofInstant(instant(), this.clock.getZone());
	}

}
