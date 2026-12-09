package com.bocho.notifier;

import java.net.URI;
import java.util.regex.Pattern;

/**
 * Webhook URL 다루기. URL 안의 토큰은 비밀번호와 같아서 로그·에러 응답·DLQ에 그대로 쓰지 않는다.
 */
final class WebhookUrls {

	/** /api/webhooks/{id}/{token} 의 토큰 부분 */
	private static final Pattern TOKEN = Pattern.compile("(/api/webhooks/\\d+/)[^\\s?\"'/]+");

	private WebhookUrls() {
	}

	/**
	 * 실제로 보낼 주소: 설정한 디스코드 주소 + 저장된 Webhook의 경로·쿼리.
	 * 운영에서는 https://discord.com 그대로라 결과가 같고(discordapp.com도 discord.com으로), 테스트에서는 가짜 서버로 간다.
	 */
	static URI target(String baseUrl, String webhookUrl) {
		URI webhook = URI.create(webhookUrl);
		String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
		String query = (webhook.getRawQuery() != null) ? "?" + webhook.getRawQuery() : "";
		return URI.create(base + webhook.getRawPath() + query);
	}

	/** 글 안에 Webhook 토큰이 있으면 **** 로 바꾼다 (예외 메시지에 주소가 섞여 들어오는 경우 대비) */
	static String scrub(String text) {
		return (text == null) ? null : TOKEN.matcher(text).replaceAll("$1****");
	}

}
