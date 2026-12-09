package com.bocho.notifier;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * 디스코드로 <b>한 번</b> 보내고, 결과를 셋으로 나눈다. 언제 다시 보낼지는 {@link NotificationDispatcher}가 정한다.
 * <pre>
 * 2xx                                  SENT      성공
 * 429 (너무 많이 보냄)                    RETRY     디스코드가 말한 시간(retry_after, 최대 60초) 뒤에
 * 5xx · 연결 실패 · 시간 초과             RETRY     간격을 늘려 가며 (1, 2, 4 … 최대 30초), 1시간 동안
 * 그 밖의 4xx (404 Webhook 삭제, 401 등)  GIVE_UP   다시 보내도 같으니 바로 포기
 * </pre>
 */
@Component
class DiscordSender {

	private final DiscordClient client;

	private final NotifierProperties properties;

	DiscordSender(DiscordClient client, NotifierProperties properties) {
		this.client = client;
		this.properties = properties;
	}

	Attempt attempt(String webhookUrl, String json) throws InterruptedException {
		try {
			DiscordClient.Response response = this.client.post(webhookUrl, json);
			if (response.success()) {
				return new Attempt(Result.SENT, response.status(), null, null);
			}
			String error = WebhookUrls.scrub(
					"HTTP " + response.status() + (response.body().isEmpty() ? "" : " " + response.body()));
			if (response.status() == 429) {
				Duration wait = (response.retryAfter() != null) ? min(response.retryAfter(), this.properties.maxRetryAfter())
						: null;
				return new Attempt(Result.RETRY, response.status(), error, wait);
			}
			if (response.status() >= 500) {
				return new Attempt(Result.RETRY, response.status(), error, null);
			}
			return new Attempt(Result.GIVE_UP, response.status(), error, null);
		}
		catch (HttpTimeoutException ex) {
			return new Attempt(Result.RETRY, null,
					"시간 초과 (" + this.properties.requestTimeout().toSeconds() + "초)", null);
		}
		catch (IOException ex) {
			return new Attempt(Result.RETRY, null, WebhookUrls.scrub("연결 실패: " + ex.getClass().getSimpleName()
					+ ((ex.getMessage() != null) ? " " + ex.getMessage() : "")), null);
		}
	}

	/** n번째 실패 뒤의 기다림: 1, 2, 4, 8 … 초, 최대 30초 */
	Duration backoff(int failures) {
		Duration wait = this.properties.initialBackoff();
		for (int i = 1; i < failures && wait.compareTo(this.properties.maxBackoff()) < 0; i++) {
			wait = wait.multipliedBy(2);
		}
		return min(wait, this.properties.maxBackoff());
	}

	private static Duration min(Duration a, Duration b) {
		return (a.compareTo(b) <= 0) ? a : b;
	}

	enum Result {

		SENT, RETRY, GIVE_UP

	}

	/**
	 * @param httpStatus 응답 코드 (연결 실패·시간 초과면 null)
	 * @param error 실패 이유 (토큰 가림)
	 * @param retryAfter 429에서 디스코드가 말한 대기 시간 (없으면 null → 보통 간격)
	 */
	record Attempt(Result result, Integer httpStatus, String error, Duration retryAfter) {
	}

}
