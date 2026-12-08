package com.bocho.common.error;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 모든 예외를 {@link ErrorResponse} 형식으로 바꾼다.
 * <p>
 * {@link ResponseEntityExceptionHandler}를 상속해서 스프링 MVC 기본 예외(405, 415, 없는 경로 404 등)도
 * 원래 상태 코드 그대로, 공통 형식으로 응답한다. 입력 검사 관련 예외는 필드 오류를 담도록 따로 처리한다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	/** {@code @Valid @RequestBody} 검사 실패 */
	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<ErrorResponse.FieldError> fieldErrors = ex.getBindingResult()
			.getFieldErrors()
			.stream()
			.map(error -> new ErrorResponse.FieldError(error.getField(), error.getDefaultMessage()))
			.toList();
		return body(ErrorResponse.of(ErrorCode.INVALID_INPUT, fieldErrors), headers);
	}

	/** {@code @RequestParam} 등 메서드 파라미터 검사 실패 (예: size=0) */
	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<ErrorResponse.FieldError> fieldErrors = ex.getParameterValidationResults()
			.stream()
			.flatMap(result -> result.getResolvableErrors()
				.stream()
				.map(MessageSourceResolvable::getDefaultMessage)
				.map(message -> new ErrorResponse.FieldError(result.getMethodParameter().getParameterName(),
						message)))
			.toList();
		return body(ErrorResponse.of(ErrorCode.INVALID_INPUT, fieldErrors), headers);
	}

	/** JSON 문법 오류, 없는 enum 값(type: "FOO") 등 */
	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return body(ErrorResponse.of(ErrorCode.INVALID_INPUT,
				"요청 본문을 읽을 수 없습니다. JSON 형식과 값(type은 HTTP/TCP/PING)을 확인하세요."), headers);
	}

	/** 경로·쿼리 값의 타입 오류 (예: /api/monitors/abc) */
	@Override
	protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		String field = (ex instanceof MethodArgumentTypeMismatchException mismatch) ? mismatch.getName()
				: (ex.getPropertyName() != null) ? ex.getPropertyName() : "parameter";
		return body(ErrorResponse.of(ErrorCode.INVALID_INPUT,
				List.of(new ErrorResponse.FieldError(field, "형식이 올바르지 않습니다."))), headers);
	}

	/**
	 * 위에서 따로 처리하지 않은 스프링 MVC 기본 예외 전부 (405, 415, 406, 없는 경로 404 등).
	 * 상태 코드는 스프링이 정한 그대로 두고 본문만 공통 형식으로 바꾼다. 405의 Allow 같은 헤더도 유지한다.
	 */
	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
			HttpStatusCode statusCode, WebRequest request) {
		ErrorCode errorCode = ErrorCode.fromStatus(statusCode);
		return ResponseEntity.status(statusCode).headers(headers).body(ErrorResponse.of(errorCode));
	}

	@ExceptionHandler(BusinessException.class)
	ResponseEntity<ErrorResponse> handleBusiness(BusinessException ex) {
		return ResponseEntity.status(ex.errorCode().status())
			.body(ErrorResponse.of(ex.errorCode(), ex.getMessage()));
	}

	/** 예상하지 못한 오류. 원인은 서버 로그에만 남기고, 응답에는 스택트레이스·내부 메시지를 넣지 않는다 */
	@ExceptionHandler(Exception.class)
	ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
		log.error("처리하지 못한 예외", ex);
		return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.status()).body(ErrorResponse.of(ErrorCode.INTERNAL_ERROR));
	}

	private static ResponseEntity<Object> body(ErrorResponse errorResponse, HttpHeaders headers) {
		return ResponseEntity.status(ErrorCode.valueOf(errorResponse.code()).status())
			.headers(headers)
			.body(errorResponse);
	}

}
