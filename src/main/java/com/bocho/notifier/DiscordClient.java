package com.bocho.notifier;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 디스코드 Webhook에 한 번 보낸다 (재시도는 {@link DiscordSender}).
 * 리다이렉트는 따라가지 않는다 — 보내는 곳은 등록 검사로 discord.com Webhook 주소만 허용돼 있다.
 */
@Component
class DiscordClient {

	private final HttpClient http;

	private final NotifierProperties properties;

	private final JsonMapper jsonMapper;

	DiscordClient(NotifierProperties properties, JsonMapper jsonMapper) {
		this.properties = properties;
		this.jsonMapper = jsonMapper;
		this.http = HttpClient.newBuilder()
			.connectTimeout(properties.requestTimeout())
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();
	}

	/**
	 * @return 디스코드 응답 (응답 코드, 429면 기다릴 시간)
	 * @throws IOException 연결 실패·시간 초과
	 */
	Response post(String webhookUrl, String json) throws IOException, InterruptedException {
		URI target = WebhookUrls.target(this.properties.discordBaseUrl(), webhookUrl);
		HttpRequest request = HttpRequest.newBuilder(target)
			.timeout(this.properties.requestTimeout())
			.header("Content-Type", "application/json")
			.header("User-Agent", "Bocho")
			.POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
			.build();
		HttpResponse<String> response = this.http.send(request,
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		return new Response(response.statusCode(), retryAfter(response), shorten(response.body()));
	}

	/** 429일 때 기다릴 시간: 본문 retry_after(초, 소수 가능) → 없으면 Retry-After 헤더(초) */
	private Duration retryAfter(HttpResponse<String> response) {
		if (response.statusCode() != 429) {
			return null;
		}
		try {
			JsonNode body = this.jsonMapper.readTree(response.body());
			if (body != null && body.has("retry_after")) {
				return Duration.ofMillis(Math.round(body.get("retry_after").asDouble() * 1000));
			}
		}
		catch (RuntimeException ex) {
			// 본문이 JSON이 아니면 헤더를 본다
		}
		Optional<String> header = response.headers().firstValue("Retry-After");
		try {
			return header.map(v -> Duration.ofMillis(Math.round(Double.parseDouble(v) * 1000))).orElse(null);
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

	private static String shorten(String body) {
		if (body == null) {
			return "";
		}
		String oneLine = body.replaceAll("\\s+", " ").trim();
		return (oneLine.length() <= 120) ? oneLine : oneLine.substring(0, 119) + "…";
	}

	/**
	 * @param retryAfter 429일 때만 값이 있을 수 있음
	 * @param body 응답 본문 앞부분 (실패 이유 기록용)
	 */
	record Response(int status, Duration retryAfter, String body) {

		boolean success() {
			return this.status >= 200 && this.status < 300;
		}

	}

}
