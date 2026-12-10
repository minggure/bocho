package com.bocho.query.dto;

import java.time.OffsetDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "확인 기록 한 건")
public record CheckResultResponse(
		@Schema(example = "123456") long id,
		@Schema(description = "확인 시각", example = "2026-12-10T14:03:20.104+09:00") OffsetDateTime checkedAt,
		@Schema(example = "true") boolean success,
		@Schema(description = "HTTP 응답 코드 (HTTP가 아니거나 응답이 없으면 null)", example = "200") Integer statusCode,
		@Schema(description = "응답 시간(ms). 실패면 실패할 때까지 걸린 시간", example = "42") long responseTimeMs,
		@Schema(description = "실패 이유 코드. 성공이면 null", example = "TIMEOUT") String failureReason,
		@Schema(description = "실패 이유 한국어 설명. 성공이면 null", example = "응답 시간 초과") String failureReasonText,
		@Schema(description = "오류 설명. 성공이면 null", example = "Read timed out") String errorMessage) {

}
