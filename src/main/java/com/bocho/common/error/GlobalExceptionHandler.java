package com.bocho.common.error;

import java.util.List;

import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * 예외를 {@link ErrorResponse} 형식으로 바꾼다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

	/** {@code @Valid @RequestBody} 검사 실패 (MethodArgumentNotValidException 포함) */
	@ExceptionHandler(BindException.class)
	ResponseEntity<ErrorResponse> handleBind(BindException ex) {
		List<ErrorResponse.FieldError> fieldErrors = ex.getBindingResult()
			.getFieldErrors()
			.stream()
			.map(error -> new ErrorResponse.FieldError(error.getField(), error.getDefaultMessage()))
			.toList();
		return respond(ErrorResponse.of(ErrorCode.INVALID_INPUT, fieldErrors));
	}

	/** {@code @RequestParam} 등 메서드 파라미터 검사 실패 (예: size=0) */
	@ExceptionHandler(HandlerMethodValidationException.class)
	ResponseEntity<ErrorResponse> handleMethodValidation(HandlerMethodValidationException ex) {
		List<ErrorResponse.FieldError> fieldErrors = ex.getParameterValidationResults()
			.stream()
			.flatMap(result -> result.getResolvableErrors()
				.stream()
				.map(MessageSourceResolvable::getDefaultMessage)
				.map(message -> new ErrorResponse.FieldError(result.getMethodParameter().getParameterName(),
						message)))
			.toList();
		return respond(ErrorResponse.of(ErrorCode.INVALID_INPUT, fieldErrors));
	}

	/** JSON 문법 오류, 없는 enum 값(type: "FOO") 등 */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ErrorResponse> handleNotReadable(HttpMessageNotReadableException ex) {
		return respond(ErrorResponse.of(ErrorCode.INVALID_INPUT,
				"요청 본문을 읽을 수 없습니다. JSON 형식과 값(type은 HTTP/TCP/PING)을 확인하세요."));
	}

	/** 경로·쿼리 값의 타입 오류 (예: /api/monitors/abc) */
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
		return respond(ErrorResponse.of(ErrorCode.INVALID_INPUT,
				List.of(new ErrorResponse.FieldError(ex.getName(), "형식이 올바르지 않습니다."))));
	}

	@ExceptionHandler(BusinessException.class)
	ResponseEntity<ErrorResponse> handleBusiness(BusinessException ex) {
		return ResponseEntity.status(ex.errorCode().status())
			.body(ErrorResponse.of(ex.errorCode(), ex.getMessage()));
	}

	private static ResponseEntity<ErrorResponse> respond(ErrorResponse body) {
		return ResponseEntity.status(ErrorCode.valueOf(body.code()).status()).body(body);
	}

}
