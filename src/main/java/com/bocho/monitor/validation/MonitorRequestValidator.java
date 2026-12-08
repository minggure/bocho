package com.bocho.monitor.validation;

import java.util.regex.Pattern;

import com.bocho.monitor.MonitorType;
import com.bocho.monitor.dto.MonitorRequest;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/**
 * <ul>
 * <li>방식별 target 형식</li>
 * <li>timeoutSeconds &lt; intervalSeconds</li>
 * <li>HTTP: expectedStatusMin ≤ expectedStatusMax</li>
 * <li>discordWebhookUrl 형식 (빈 문자열은 허용 = 없음/삭제)</li>
 * </ul>
 * 단일 필드 검사(@NotNull, @Min 등)에서 이미 걸린 값은 여기서 다시 오류를 내지 않는다.
 */
public class MonitorRequestValidator implements ConstraintValidator<ValidMonitorRequest, MonitorRequest> {

	/** https://discord.com/api/webhooks/{숫자 id}/{토큰} (discordapp.com도 허용) */
	private static final Pattern DISCORD_WEBHOOK = Pattern
		.compile("^https://(discord|discordapp)\\.com/api/webhooks/\\d+/[A-Za-z0-9_-]+$");

	@Override
	public boolean isValid(MonitorRequest request, ConstraintValidatorContext context) {
		if (request == null) {
			return true;
		}
		context.disableDefaultConstraintViolation();
		boolean valid = true;

		if (request.type() != null && request.target() != null && !request.target().isBlank()) {
			String error = TargetFormat.validate(request.type(), request.target());
			if (error != null) {
				valid = reject(context, "target", error);
			}
		}

		if (request.intervalSeconds() != null && request.timeoutSecondsOrDefault() >= request.intervalSeconds()) {
			valid = reject(context, "timeoutSeconds", "체크 주기(intervalSeconds)보다 작아야 합니다.");
		}

		if (request.type() == MonitorType.HTTP
				&& request.expectedStatusMinOrDefault() > request.expectedStatusMaxOrDefault()) {
			valid = reject(context, "expectedStatusMin", "expectedStatusMax보다 클 수 없습니다.");
		}

		String webhook = request.discordWebhookUrl();
		if (webhook != null && !webhook.isEmpty() && !DISCORD_WEBHOOK.matcher(webhook).matches()) {
			valid = reject(context, "discordWebhookUrl",
					"디스코드 Webhook URL(https://discord.com/api/webhooks/{id}/{token}) 형식이어야 합니다.");
		}
		return valid;
	}

	private static boolean reject(ConstraintValidatorContext context, String field, String message) {
		context.buildConstraintViolationWithTemplate(escape(message)).addPropertyNode(field).addConstraintViolation();
		return false;
	}

	/** 메시지 템플릿 해석({ }, $)을 막는다 */
	private static String escape(String message) {
		return message.replace("\\", "\\\\").replace("{", "\\{").replace("}", "\\}").replace("$", "\\$");
	}

}
