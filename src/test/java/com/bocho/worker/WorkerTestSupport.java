package com.bocho.worker;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.kafka.KafkaContainer;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.check.message.CheckResultMessage;
import com.bocho.config.KafkaTopics;
import com.bocho.monitor.MonitorType;

import tools.jackson.databind.json.JsonMapper;

/**
 * 워커 통합 테스트 공통: 지시서를 check.request에 직접 넣고, check.result에서 결과를 기다린다.
 */
abstract class WorkerTestSupport {

	static TestHttpServer server;

	@Autowired
	KafkaTemplate<String, String> kafkaTemplate;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	KafkaContainer kafka;

	TopicReader results;

	@BeforeAll
	static void startServer() throws Exception {
		server = new TestHttpServer();
	}

	@AfterAll
	static void stopServer() {
		server.close();
	}

	@BeforeEach
	void openReader() {
		this.results = new TopicReader(this.kafka.getBootstrapServers(), KafkaTopics.CHECK_RESULT);
	}

	@AfterEach
	void closeReader() {
		this.results.close();
	}

	static CheckRequestMessage request(long monitorId, MonitorType type, String target, int timeoutSeconds) {
		return request(monitorId, type, target, timeoutSeconds, null, null);
	}

	static CheckRequestMessage request(long monitorId, MonitorType type, String target, int timeoutSeconds,
			Integer expectedMin, Integer expectedMax) {
		return new CheckRequestMessage(UUID.randomUUID().toString(), monitorId, type, target, timeoutSeconds,
				expectedMin, expectedMax, OffsetDateTime.now());
	}

	void send(CheckRequestMessage request) throws Exception {
		sendRaw(request.monitorId().toString(), this.jsonMapper.writeValueAsString(request));
	}

	void sendRaw(String key, String value) throws Exception {
		this.kafkaTemplate.send(KafkaTopics.CHECK_REQUEST, key, value).get(10, TimeUnit.SECONDS);
	}

	ConsumerRecord<String, String> awaitRecord(String requestId, Duration timeout) {
		return this.results.await(r -> r.value().contains("\"requestId\":\"" + requestId + "\""), timeout)
			.orElseThrow(() -> new AssertionError("check.result에 결과가 오지 않음: " + requestId));
	}

	CheckResultMessage awaitResult(CheckRequestMessage request, Duration timeout) {
		return this.jsonMapper.readValue(awaitRecord(request.requestId(), timeout).value(), CheckResultMessage.class);
	}

	CheckResultMessage check(CheckRequestMessage request) throws Exception {
		send(request);
		return awaitResult(request, Duration.ofSeconds(request.timeoutSeconds() + 20));
	}

}
