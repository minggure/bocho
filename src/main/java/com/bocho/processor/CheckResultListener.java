package com.bocho.processor;

import java.util.ArrayList;
import java.util.List;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckResultMessage;
import com.bocho.config.KafkaTopics;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결과처리기 입구: {@code check.result}를 <b>묶음으로</b> 소비한다 (batch = 한 번 poll로 받은 여러 건을 List로).
 * 깨진 메시지는 WARN 후 빼고 나머지만 처리한다 → 같은 메시지를 무한 재시도하지 않는다.
 * 묶음 처리 중 DB 오류 같은 예외가 나면 {@link ProcessorConfig}의 오류 처리기가 묶음을 다시 시도한다.
 */
@Component
class CheckResultListener {

	private static final Logger log = LoggerFactory.getLogger(CheckResultListener.class);

	private final JsonMapper jsonMapper;

	private final ResultProcessor processor;

	private final ProcessorStats stats;

	CheckResultListener(JsonMapper jsonMapper, ResultProcessor processor, ProcessorStats stats) {
		this.jsonMapper = jsonMapper;
		this.processor = processor;
		this.stats = stats;
	}

	@KafkaListener(topics = KafkaTopics.CHECK_RESULT, groupId = "${bocho.processor.group-id:bocho-processor}",
			concurrency = "${bocho.processor.concurrency:3}", autoStartup = "${bocho.processor.enabled:true}",
			batch = "true")
	void onMessages(List<ConsumerRecord<String, String>> records) {
		List<CheckResultMessage> results = new ArrayList<>(records.size());
		for (ConsumerRecord<String, String> record : records) {
			try {
				if (record.value() == null) {
					throw new IllegalArgumentException("값이 비어 있음");
				}
				CheckResultMessage result = this.jsonMapper.readValue(record.value(), CheckResultMessage.class);
				if (result.requestId() == null || result.monitorId() == null || result.scheduledAt() == null
						|| result.checkedAt() == null) {
					throw new IllegalArgumentException("필수 값 누락");
				}
				results.add(result);
			}
			catch (JacksonException | IllegalArgumentException ex) {
				this.stats.recordMalformed();
				String message = String.valueOf(ex.getMessage()).replaceAll("\\s+", " ");
				log.warn("형식이 깨진 check.result 건너뜀 (partition={}, offset={}): {}", record.partition(),
						record.offset(), message.length() <= 200 ? message : message.substring(0, 199) + "…");
			}
		}
		this.processor.process(results);
	}

}
