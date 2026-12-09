package com.bocho.worker;

import java.time.Clock;
import java.time.Duration;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.config.KafkaTopics;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 워커 입구: {@code check.request}를 소비한다 (컨슈머 그룹 bocho-worker, 컨슈머 3개 = 파티션 3칸을 하나씩).
 * <ul>
 * <li>형식이 깨진 메시지 → WARN 후 건너뜀. 예외를 밖으로 던지지 않으므로 같은 메시지를 무한 재시도하지 않는다</li>
 * <li>예정 시각보다 staleAfter(기본 60초) 넘게 지난 지시서 → 확인하지 않고 건너뜀 (Kafka가 밀렸다 풀릴 때 몰아서 확인 방지)</li>
 * <li>나머지는 {@link CheckDispatcher}에 맡기고 바로 다음 메시지로 넘어간다</li>
 * </ul>
 */
@Component
class CheckRequestListener {

	private static final Logger log = LoggerFactory.getLogger(CheckRequestListener.class);

	private final JsonMapper jsonMapper;

	private final CheckDispatcher dispatcher;

	private final WorkerStats stats;

	private final WorkerProperties properties;

	private final Clock clock;

	CheckRequestListener(JsonMapper jsonMapper, CheckDispatcher dispatcher, WorkerStats stats,
			WorkerProperties properties, Clock clock) {
		this.jsonMapper = jsonMapper;
		this.dispatcher = dispatcher;
		this.stats = stats;
		this.properties = properties;
		this.clock = clock;
	}

	@KafkaListener(topics = KafkaTopics.CHECK_REQUEST, groupId = "${bocho.worker.group-id:bocho-worker}",
			concurrency = "${bocho.worker.concurrency:3}", autoStartup = "${bocho.worker.enabled:true}")
	void onMessage(ConsumerRecord<String, String> record) {
		CheckRequestMessage request = parse(record);
		if (request == null) {
			this.stats.recordMalformed();
			return;
		}
		Duration age = Duration.between(request.scheduledAt().toInstant(), this.clock.instant());
		if (age.compareTo(this.properties.staleAfter()) > 0) {
			this.stats.recordStale();
			log.debug("오래된 지시서 건너뜀 monitorId={} requestId={} ({}초 지남)", request.monitorId(),
					request.requestId(), age.toSeconds());
			return;
		}
		try {
			this.dispatcher.submit(request);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt(); // 앱 종료 중
		}
	}

	private CheckRequestMessage parse(ConsumerRecord<String, String> record) {
		try {
			if (record.value() == null) {
				throw new IllegalArgumentException("값이 비어 있음");
			}
			CheckRequestMessage request = this.jsonMapper.readValue(record.value(), CheckRequestMessage.class);
			if (request.requestId() == null || request.monitorId() == null || request.type() == null
					|| request.target() == null || request.scheduledAt() == null || request.timeoutSeconds() <= 0) {
				throw new IllegalArgumentException("필수 값 누락");
			}
			return request;
		}
		catch (JacksonException | IllegalArgumentException ex) {
			log.warn("형식이 깨진 check.request 건너뜀 (partition={}, offset={}): {}", record.partition(), record.offset(),
					shorten(ex.getMessage()));
			return null;
		}
	}

	private static String shorten(String message) {
		if (message == null) {
			return "";
		}
		String oneLine = message.replaceAll("\\s+", " ");
		return (oneLine.length() <= 200) ? oneLine : oneLine.substring(0, 199) + "…";
	}

}
