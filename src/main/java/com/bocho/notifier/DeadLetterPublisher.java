package com.bocho.notifier;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import com.bocho.config.KafkaTopics;

import tools.jackson.databind.json.JsonMapper;

/**
 * 끝내 못 보낸 통보를 DLQ 토픽({@code monitor.status-changed.dlq})에 보관한다.
 * 내용 = 원본 통보(그대로) + 실패 이유 + 보낸 횟수. Webhook URL은 넣지 않는다(원본 통보에도 없음).
 */
@Component
class DeadLetterPublisher {

	private static final Logger log = LoggerFactory.getLogger(DeadLetterPublisher.class);

	private final KafkaTemplate<String, String> kafkaTemplate;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	DeadLetterPublisher(KafkaTemplate<String, String> kafkaTemplate, JsonMapper jsonMapper, Clock clock) {
		this.kafkaTemplate = kafkaTemplate;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	void publish(long monitorId, String originalJson, int attempts, Integer httpStatus, String error) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("event", this.jsonMapper.readTree(originalJson));
		body.put("attempts", attempts);
		body.put("httpStatus", httpStatus);
		body.put("error", WebhookUrls.scrub(error));
		body.put("failedAt", OffsetDateTime.now(this.clock).toString());
		try {
			this.kafkaTemplate
				.send(KafkaTopics.MONITOR_STATUS_CHANGED_DLQ, Long.toString(monitorId),
						this.jsonMapper.writeValueAsString(body))
				.get(15, TimeUnit.SECONDS);
		}
		catch (Exception ex) {
			if (ex instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			// DB에는 FAILED로 남아 있으므로 사람이 찾을 수는 있다
			log.warn("DLQ 발행 실패 (monitorId={}): {}", monitorId, ex.toString());
		}
	}

}
