package com.bocho.query.dto;

import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "가동률 (24h / 7d / 30d)")
public record UptimeResponse(
		@Schema(example = "1") long monitorId,
		@Schema(description = "계산 기준 시각(= 기간의 끝)", example = "2026-12-10T14:00:00+09:00") OffsetDateTime calculatedAt,
		@Schema(description = "24h, 7d, 30d 순서") List<Period> periods) {

	@Schema(description = "한 기간의 가동률")
	public record Period(
			@Schema(example = "24h") String range,
			@Schema(description = "기간 시작", example = "2026-12-09T14:00:00+09:00") OffsetDateTime from,
			@Schema(description = "기간 끝", example = "2026-12-10T14:00:00+09:00") OffsetDateTime to,
			@Schema(description = "가동률(%, 소수 둘째 자리에서 버림). 감시한 시간이 없으면(기간 내내 정지·방금 등록) null",
					example = "95.83") Double uptimePercent,
			@Schema(description = "감시 시간(초) = 기간 − 정지 − 등록 전", example = "86400") long monitoredSeconds,
			@Schema(description = "장애 시간(초). 장애 중 정지한 시간은 빠짐", example = "3600") long downtimeSeconds,
			@Schema(description = "기간 안의 정지 시간(초)", example = "0") long pausedSeconds,
			@Schema(description = "기간과 겹치는 장애 수", example = "1") int incidentCount) {
	}

}
