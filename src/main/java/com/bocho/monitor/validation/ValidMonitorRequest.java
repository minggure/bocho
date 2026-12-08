package com.bocho.monitor.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

/**
 * 여러 필드를 함께 봐야 하는 모니터 요청 검사. 오류는 해당 필드(target, timeoutSeconds 등)에 붙는다.
 */
@Documented
@Constraint(validatedBy = MonitorRequestValidator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidMonitorRequest {

	String message() default "모니터 요청이 올바르지 않습니다.";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

}
