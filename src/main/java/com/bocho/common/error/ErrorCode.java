package com.bocho.common.error;

import org.springframework.http.HttpStatus;

/**
 * API 에러 코드. 응답의 {@code code} 값과 HTTP 상태, 기본 메시지를 함께 관리한다.
 */
public enum ErrorCode {

	INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값이 올바르지 않습니다."),
	MONITOR_NOT_FOUND(HttpStatus.NOT_FOUND, "모니터를 찾을 수 없습니다.");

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

}
