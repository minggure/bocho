package com.bocho.monitor.dto;

import com.bocho.monitor.Monitor;
import com.bocho.monitor.MonitorType;
import com.bocho.monitor.validation.ValidMonitorRequest;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 모니터 등록·수정 요청. 방식별 target 형식, timeout &lt; interval, 응답 코드 범위, Webhook 형식은
 * {@link ValidMonitorRequest}가 검사한다. {@code status}처럼 여기 없는 필드는 보내도 무시된다.
 */
@ValidMonitorRequest
@Schema(description = "모니터 등록·수정 요청")
public record MonitorRequest(

		@Schema(description = "모니터 이름 (1~100자)", example = "내 블로그", requiredMode = Schema.RequiredMode.REQUIRED)
		@NotBlank(message = "필수 입력입니다.")
		@Size(max = 100, message = "100자 이하여야 합니다.")
		String name,

		@Schema(description = "체크 방식", example = "HTTP", requiredMode = Schema.RequiredMode.REQUIRED)
		@NotNull(message = "필수 입력입니다.")
		MonitorType type,

		@Schema(description = """
				감시 대상. 방식별 형식
				- HTTP: http:// 또는 https:// URL (예: https://myblog.com/health)
				- TCP: 호스트:포트 (예: db.myserver.com:5432)
				- PING: 호스트명 또는 IP (예: 8.8.8.8)""", example = "https://myblog.com/health",
				requiredMode = Schema.RequiredMode.REQUIRED)
		@NotBlank(message = "필수 입력입니다.")
		@Size(max = 500, message = "500자 이하여야 합니다.")
		String target,

		@Schema(description = "체크 주기(초), 30 ~ 86400", example = "60", requiredMode = Schema.RequiredMode.REQUIRED)
		@NotNull(message = "필수 입력입니다.")
		@Min(value = 30, message = "30 이상이어야 합니다.")
		@Max(value = 86400, message = "86400 이하여야 합니다.")
		Integer intervalSeconds,

		@Schema(description = "타임아웃(초), 1 ~ 30, 체크 주기보다 작아야 함. 생략 시 5", example = "5")
		@Min(value = 1, message = "1 이상이어야 합니다.")
		@Max(value = 30, message = "30 이하여야 합니다.")
		Integer timeoutSeconds,

		@Schema(description = "정상으로 볼 HTTP 응답 코드 최솟값 (HTTP만, 100~599). 생략 시 200", example = "200")
		@Min(value = 100, message = "100 이상이어야 합니다.")
		@Max(value = 599, message = "599 이하여야 합니다.")
		Integer expectedStatusMin,

		@Schema(description = "정상으로 볼 HTTP 응답 코드 최댓값 (HTTP만, 100~599). 생략 시 299", example = "299")
		@Min(value = 100, message = "100 이상이어야 합니다.")
		@Max(value = 599, message = "599 이하여야 합니다.")
		Integer expectedStatusMax,

		@Schema(description = """
				디스코드 Webhook URL (선택). 비우면 알림 없음.
				수정(PUT) 시 생략하면 기존 값 유지, 빈 문자열("")이면 삭제""",
				example = "https://discord.com/api/webhooks/123456789012345678/abcdefgHIJKLMN_opqrstu-vwxyz")
		@Size(max = 500, message = "500자 이하여야 합니다.")
		String discordWebhookUrl) {

	public int timeoutSecondsOrDefault() {
		return (this.timeoutSeconds != null) ? this.timeoutSeconds : Monitor.DEFAULT_TIMEOUT_SECONDS;
	}

	public int expectedStatusMinOrDefault() {
		return (this.expectedStatusMin != null) ? this.expectedStatusMin : Monitor.DEFAULT_EXPECTED_STATUS_MIN;
	}

	public int expectedStatusMaxOrDefault() {
		return (this.expectedStatusMax != null) ? this.expectedStatusMax : Monitor.DEFAULT_EXPECTED_STATUS_MAX;
	}

}
