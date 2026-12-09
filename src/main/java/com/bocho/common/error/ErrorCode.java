package com.bocho.common.error;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * API 에러 코드. 응답의 {@code code} 값과 HTTP 상태, 기본 메시지를 함께 관리한다.
 */
public enum ErrorCode {

	INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값이 올바르지 않습니다."),
	NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 주소를 찾을 수 없습니다."),
	METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."),
	NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "요청한 응답 형식(Accept)을 지원하지 않습니다."),
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 Content-Type입니다. application/json으로 보내세요."),
	MONITOR_NOT_FOUND(HttpStatus.NOT_FOUND, "모니터를 찾을 수 없습니다."),
	NO_WEBHOOK(HttpStatus.BAD_REQUEST, "이 모니터에는 디스코드 Webhook이 등록돼 있지 않습니다."),
	DISCORD_FAILED(HttpStatus.BAD_GATEWAY, "디스코드로 알림을 보내지 못했습니다."),
	INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내부 오류가 발생했습니다.");

	private final HttpStatus status;

	private final String message;

	ErrorCode(HttpStatus status, String message) {
		this.status = status;
		this.message = message;
	}

	public HttpStatus status() {
		return this.status;
	}

	public String message() {
		return this.message;
	}

	/**
	 * 스프링 기본 예외의 HTTP 상태에 맞는 코드. 목록에 없는 4xx는 INVALID_INPUT, 5xx는 INTERNAL_ERROR.
	 */
	public static ErrorCode fromStatus(HttpStatusCode status) {
		return switch (status.value()) {
			case 400 -> INVALID_INPUT;
			case 404 -> NOT_FOUND;
			case 405 -> METHOD_NOT_ALLOWED;
			case 406 -> NOT_ACCEPTABLE;
			case 415 -> UNSUPPORTED_MEDIA_TYPE;
			default -> status.is5xxServerError() ? INTERNAL_ERROR : INVALID_INPUT;
		};
	}

}
