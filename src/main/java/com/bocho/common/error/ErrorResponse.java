package com.bocho.common.error;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 모든 API 에러의 공통 응답 형식.
 */
@Schema(description = "에러 응답")
public record ErrorResponse(
		@Schema(description = "에러 코드", example = "INVALID_INPUT") String code,
		@Schema(description = "에러 메시지", example = "입력값이 올바르지 않습니다.") String message,
		@Schema(description = "필드별 입력 오류 (입력 검사 실패 시)") List<FieldError> fieldErrors) {

	public static ErrorResponse of(ErrorCode errorCode) {
		return new ErrorResponse(errorCode.name(), errorCode.message(), List.of());
	}

	public static ErrorResponse of(ErrorCode errorCode, String message) {
		return new ErrorResponse(errorCode.name(), message, List.of());
	}

	public static ErrorResponse of(ErrorCode errorCode, List<FieldError> fieldErrors) {
		return new ErrorResponse(errorCode.name(), errorCode.message(), fieldErrors);
	}

	@Schema(description = "필드 오류")
	public record FieldError(
			@Schema(example = "intervalSeconds") String field,
			@Schema(example = "30 이상이어야 합니다.") String message) {
	}

}
