package com.bocho.query;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

import org.springframework.stereotype.Component;

/**
 * DB 시각(LocalDateTime, 앱 시간대로 저장) ↔ 응답 시각(OffsetDateTime, +09:00). 현재 시각도 여기서 얻는다(테스트에서 시계 조작).
 */
@Component
class QueryTimes {

	private final Clock clock;

	QueryTimes(Clock clock) {
		this.clock = clock;
	}

	LocalDateTime now() {
		return LocalDateTime.now(this.clock);
	}

	java.time.ZoneId zone() {
		return this.clock.getZone();
	}

	OffsetDateTime toOffset(LocalDateTime time) {
		return (time != null) ? time.atZone(this.clock.getZone()).toOffsetDateTime() : null;
	}

	/** 요청으로 받은 시각(+09:00, Z 등 아무 오프셋)을 같은 순간의 앱 시간대 LocalDateTime으로 */
	LocalDateTime toLocal(OffsetDateTime time) {
		return (time != null) ? time.atZoneSameInstant(this.clock.getZone()).toLocalDateTime() : null;
	}

}
