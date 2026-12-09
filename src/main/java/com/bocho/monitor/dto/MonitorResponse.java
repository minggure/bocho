package com.bocho.monitor.dto;

import java.time.LocalDateTime;

import com.bocho.monitor.Monitor;
import com.bocho.monitor.MonitorStatus;
import com.bocho.monitor.MonitorType;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 모니터 응답. Webhook URL은 비밀값(토큰 포함)이라 원문 대신 마스킹한 값만 내보낸다.
 */
@Schema(description = "모니터")
public record MonitorResponse(
		@Schema(example = "1") Long id,
		@Schema(example = "내 블로그") String name,
		@Schema(example = "HTTP") MonitorType type,
		@Schema(example = "https://myblog.com/health") String target,
		@Schema(example = "60") int intervalSeconds,
		@Schema(example = "5") int timeoutSeconds,
		@Schema(description = "HTTP가 아니면 null", example = "200") Integer expectedStatusMin,
		@Schema(description = "HTTP가 아니면 null", example = "299") Integer expectedStatusMax,
		@Schema(description = "Webhook 등록 여부", example = "true") boolean hasDiscordWebhook,
		@Schema(description = "마스킹된 Webhook URL (끝 4자리만 표시). 없으면 null",
				example = "https://discord.com/api/webhooks/****wxyz") String discordWebhookMasked,
		@Schema(description = "false면 일시정지", example = "true") boolean enabled,
		@Schema(description = "현재 상태 (API로 변경 불가)", example = "UNKNOWN") MonitorStatus status,
		@Schema(description = "마지막 확인 시각. 아직 없으면 null") LocalDateTime lastCheckedAt,
		@Schema(description = "상태가 마지막으로 바뀐 시각. 아직 없으면 null") LocalDateTime statusChangedAt,
		LocalDateTime createdAt,
		LocalDateTime updatedAt) {

	private static final String WEBHOOK_PATH = "/api/webhooks/";

	private static final int VISIBLE_SUFFIX_LENGTH = 4;

	public static MonitorResponse from(Monitor monitor) {
		String webhook = monitor.getDiscordWebhookUrl();
		return new MonitorResponse(monitor.getId(), monitor.getName(), monitor.getType(), monitor.getTarget(),
				monitor.getIntervalSeconds(), monitor.getTimeoutSeconds(), monitor.getExpectedStatusMin(),
				monitor.getExpectedStatusMax(), webhook != null, maskWebhook(webhook), monitor.isEnabled(),
				monitor.getStatus(), monitor.getLastCheckedAt(), monitor.getStatusChangedAt(), monitor.getCreatedAt(),
				monitor.getUpdatedAt());
	}

	/**
	 * https://discord.com/api/webhooks/{id}/{token} → https://discord.com/api/webhooks/****{token 끝 4자리}.
	 * 쿼리(?thread_id=...)는 비밀이 아니므로 뒤에 그대로 붙인다.
	 */
	public static String maskWebhook(String url) {
		if (url == null) {
			return null;
		}
		int queryIndex = url.indexOf('?');
		if (queryIndex >= 0) {
			return maskWebhook(url.substring(0, queryIndex)) + url.substring(queryIndex);
		}
		int pathIndex = url.indexOf(WEBHOOK_PATH);
		String prefix = (pathIndex >= 0) ? url.substring(0, pathIndex + WEBHOOK_PATH.length()) : "";
		String suffix = (url.length() > VISIBLE_SUFFIX_LENGTH) ? url.substring(url.length() - VISIBLE_SUFFIX_LENGTH)
				: "";
		return prefix + "****" + suffix;
	}

}
