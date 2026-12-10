package com.bocho.query.dto;

import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "응답 시간 그래프 데이터 (구간별로 묶음)")
public record ResponseTimesResponse(
		@Schema(example = "1") long monitorId,
		@Schema(example = "24h") String range,
		@Schema(description = "한 구간의 길이(분). 24h=5, 7d=60, 30d=360", example = "5") long bucketMinutes,
		@Schema(description = "첫 구간 시작 (구간 길이에 맞춰 내림한 시각)", example = "2026-12-09T14:00:00+09:00") OffsetDateTime from,
		@Schema(description = "끝 (지금)", example = "2026-12-10T14:03:21+09:00") OffsetDateTime to,
		@Schema(description = "시간순. 확인이 없던 구간도 빠짐없이 들어 있다(checks=0, 응답 시간 null)") List<Bucket> buckets) {

	@Schema(description = "한 구간")
	public record Bucket(
			@Schema(description = "구간 시작", example = "2026-12-10T14:00:00+09:00") OffsetDateTime start,
			@Schema(description = "성공한 확인의 평균 응답 시간(ms, 반올림). 성공이 없으면 null", example = "45") Long avgResponseTimeMs,
			@Schema(description = "성공한 확인의 최대 응답 시간(ms). 성공이 없으면 null", example = "120") Long maxResponseTimeMs,
			@Schema(description = "확인 수", example = "10") long checks,
			@Schema(description = "그중 실패 수", example = "0") long failures) {
	}

}
