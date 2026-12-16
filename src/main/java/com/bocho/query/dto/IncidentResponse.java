package com.bocho.query.dto;

import java.time.OffsetDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "장애 한 건")
public record IncidentResponse(
		@Schema(example = "7") long id,
		@Schema(example = "1") long monitorId,
		@Schema(example = "웹 서버 1호기") String monitorName,
		@Schema(description = "장애 시작 (연속 실패가 기준 횟수에 닿은 확인 시각)", example = "2026-12-10T13:58:02.331+09:00") OffsetDateTime startedAt,
		@Schema(description = "복구 시각. 진행 중이면 null", example = "2026-12-10T14:02:05.120+09:00") OffsetDateTime endedAt,
		@Schema(description = "진행 중 여부", example = "false") boolean ongoing,
		@Schema(description = "지속 시간(초). 진행 중이면 지금까지 (중간에 정지한 시간도 포함)", example = "243") long durationSeconds,
		@Schema(description = "지속 시간 한국어", example = "4분 3초") String durationText,
		@Schema(description = "장애 시작 때 실패 이유 코드", example = "TIMEOUT") String failureReason,
		@Schema(description = "실패 이유 한국어 설명", example = "응답 시간 초과") String failureReasonText,
		@Schema(description = "오류 설명", example = "Read timed out") String errorMessage) {

}
