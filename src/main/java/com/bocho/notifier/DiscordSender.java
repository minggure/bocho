package com.bocho.notifier;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 디스코드로 보내고, 응답에 따라 다시 보낼지 정한다.
 * <pre>
 * 2xx                         성공
 * 429 (너무 많이 보냄)          디스코드가 말한 시간(retry_after, 최대 60초)만큼 기다렸다 다시
 * 5xx · 연결 실패 · 시간 초과    1, 2, 4, 8초… 기다렸다 다시 (최대 5번 보냄)
 * 그 밖의 4xx (404 Webhook 삭제 등)  다시 보내도 똑같으니 바로 포기
 * </pre>
 * 재시도는 이 스레드에서 기다리며 한다 → 같은 모니터의 다음 알림(복구)은 이게 끝난 뒤에 보내진다.
 */
@Component
class DiscordSender {

	private static final Logger log = LoggerFactory.getLogger(DiscordSender.class);

	private final DiscordClient client;

	private final NotifierProperties properties;

	DiscordSender(DiscordClient client, NotifierProperties properties) {
		this.client = client;
		this.properties = properties;
	}

	/** 재시도 규칙대로 보낸다 */
	Delivery send(String webhookUrl, String json) throws InterruptedException {
		return send(webhookUrl, json, Math.max(1, this.properties.maxAttempts()));
	}

	/** 한 번만 보낸다 (테스트 알림) */
	Delivery sendOnce(String webhookUrl, String json) throws InterruptedException {
		return send(webhookUrl, json, 1);
	}

	private Delivery send(String webhookUrl, String json, int maxAttempts) throws InterruptedException {
		Duration backoff = this.properties.initialBackoff();
		Integer lastStatus = null;
		String lastError = null;
		for (int attempt = 1; attempt <= maxAttempts; attempt++) {
			Duration wait;
			try {
				DiscordClient.Response response = this.client.post(webhookUrl, json);
				lastStatus = response.status();
				if (response.success()) {
					return new Delivery(true, attempt, lastStatus, null);
				}
				lastError = "HTTP " + response.status() + (response.body().isEmpty() ? "" : " " + response.body());
				if (response.status() == 429) {
					Duration asked = (response.retryAfter() != null) ? response.retryAfter() : backoff;
					wait = min(asked, this.properties.maxRetryAfter());
				}
				else if (response.status() >= 500) {
					wait = backoff;
					backoff = min(backoff.multipliedBy(2), this.properties.maxBackoff());
				}
				else {
					return new Delivery(false, attempt, lastStatus, WebhookUrls.scrub(lastError)); // 4xx: 포기
				}
			}
			catch (HttpTimeoutException ex) {
				lastStatus = null;
				lastError = "시간 초과 (" + this.properties.requestTimeout().toSeconds() + "초)";
				wait = backoff;
				backoff = min(backoff.multipliedBy(2), this.properties.maxBackoff());
			}
			catch (IOException ex) {
				lastStatus = null;
				lastError = "연결 실패: " + ex.getClass().getSimpleName()
						+ ((ex.getMessage() != null) ? " " + ex.getMessage() : "");
				wait = backoff;
				backoff = min(backoff.multipliedBy(2), this.properties.maxBackoff());
			}
			if (attempt < maxAttempts) {
				log.debug("디스코드 전송 실패, {}ms 뒤 다시 ({}번째): {}", wait.toMillis(), attempt,
						WebhookUrls.scrub(lastError));
				Thread.sleep(wait.toMillis());
			}
		}
		return new Delivery(false, maxAttempts, lastStatus, WebhookUrls.scrub(lastError));
	}

	private static Duration min(Duration a, Duration b) {
		return (a.compareTo(b) <= 0) ? a : b;
	}

	/**
	 * @param attempts 실제로 보낸 횟수
	 * @param httpStatus 마지막 응답 코드 (연결 실패면 null)
	 * @param error 실패 이유 (토큰 가림)
	 */
	record Delivery(boolean success, int attempts, Integer httpStatus, String error) {
	}

}
