package com.bocho.common.error;

/**
 * {@link ErrorCode}를 가진 업무 예외. {@link GlobalExceptionHandler}가 공통 에러 응답으로 바꾼다.
 */
public class BusinessException extends RuntimeException {

	private final ErrorCode errorCode;

	public BusinessException(ErrorCode errorCode, String message) {
		super(message);
		this.errorCode = errorCode;
	}

	public ErrorCode errorCode() {
		return this.errorCode;
	}

}
