package com.bocho.schedule;

import java.util.concurrent.CompletableFuture;

import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.config.KafkaTopics;

import tools.jackson.databind.json.JsonMapper;

/**
 * 순찰 지시서를 {@code check.request} 토픽에 JSON 문자열로 발행한다.
 * 메시지 키 = monitorId → 같은 모니터는 항상 같은 파티션에 들어가 순서가 지켜진다.
 */
@Component
public class CheckRequestPublisher {

	private final KafkaTemplate<String, String> kafkaTemplate;

	private final JsonMapper jsonMapper;

	public CheckRequestPublisher(KafkaTemplate<String, String> kafkaTemplate, JsonMapper jsonMapper) {
		this.kafkaTemplate = kafkaTemplate;
		this.jsonMapper = jsonMapper;
	}

	/**
	 * 비동기 발행. 반환된 future가 성공으로 끝나야 브로커가 실제로 저장한 것이다.
	 * 브로커에 연결할 수 없으면 바로 예외가 나거나 실패한 future가 돌아온다.
	 */
	public CompletableFuture<SendResult<String, String>> publish(CheckRequestMessage message) {
		String key = message.monitorId().toString();
		String value = this.jsonMapper.writeValueAsString(message);
		return this.kafkaTemplate.send(KafkaTopics.CHECK_REQUEST, key, value);
	}

}
