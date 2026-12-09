package com.bocho.worker;

import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckResultMessage;
import com.bocho.config.KafkaTopics;

import tools.jackson.databind.json.JsonMapper;

/**
 * 결과를 {@code check.result}에 발행한다. 키 = monitorId → 같은 모니터의 결과는 같은 파티션에 순서대로.
 * Kafka가 응답하지 않으면 1초, 2초… 쉬고 다시 시도하고, 끝내 실패하면 WARN을 남기고 버린다 (앱은 계속 돈다).
 * 그 모니터는 다음 주기에 다시 확인된다.
 */
@Component
class CheckResultPublisher {

	private static final Logger log = LoggerFactory.getLogger(CheckResultPublisher.class);

	private final KafkaTemplate<String, String> kafkaTemplate;

	private final JsonMapper jsonMapper;

	private final WorkerProperties properties;

	CheckResultPublisher(KafkaTemplate<String, String> kafkaTemplate, JsonMapper jsonMapper,
			WorkerProperties properties) {
		this.kafkaTemplate = kafkaTemplate;
		this.jsonMapper = jsonMapper;
		this.properties = properties;
	}

	/**
	 * 브로커가 저장했다고 답할 때까지 기다린다 (가상 스레드라 기다려도 비용이 거의 없다).
	 * @return 발행 성공 여부
	 */
	boolean publish(CheckResultMessage result) throws InterruptedException {
		String key = result.monitorId().toString();
		String value = this.jsonMapper.writeValueAsString(result);
		int attempts = Math.max(1, this.properties.publishAttempts());
		for (int attempt = 1;; attempt++) {
			try {
				this.kafkaTemplate.send(KafkaTopics.CHECK_RESULT, key, value)
					.get(this.properties.publishTimeout().toMillis(), TimeUnit.MILLISECONDS);
				return true;
			}
			catch (InterruptedException ex) {
				throw ex;
			}
			catch (Exception ex) {
				if (attempt >= attempts) {
					log.warn("check.result 발행 실패, {}번 시도 후 버림 (monitorId={}, requestId={}): {}", attempts,
							result.monitorId(), result.requestId(), Failures.describe(ex));
					return false;
				}
				Thread.sleep(1000L * attempt);
			}
		}
	}

}
