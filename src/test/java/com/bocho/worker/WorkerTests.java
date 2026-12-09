package com.bocho.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import com.bocho.TestcontainersConfiguration;
import com.bocho.check.message.CheckRequestMessage;
import com.bocho.check.message.CheckResultMessage;
import com.bocho.check.message.FailureReason;
import com.bocho.config.KafkaTopics;
import com.bocho.monitor.MonitorService;
import com.bocho.monitor.MonitorType;
import com.bocho.monitor.dto.MonitorRequest;
import com.bocho.schedule.CheckScheduler;
import com.bocho.schedule.MonitorScheduleStore;
import com.jayway.jsonpath.JsonPath;

/**
 * 워커 통합 테스트 (Testcontainers Kafka + 로컬 HTTP 서버). 내부 주소 허용 켜짐(테스트 기본값).
 * 스케줄러 1초 자동 실행은 끄고, 지시서를 check.request에 직접 넣는다 (끝까지 흐름 테스트만 스케줄러를 직접 실행).
 */
@SpringBootTest(properties = { "bocho.scheduler.enabled=false", "bocho.worker.enabled=true" })
@Import(TestcontainersConfiguration.class)
class WorkerTests extends WorkerTestSupport {

	@Autowired
	MonitorService monitorService;

	@Autowired
	CheckScheduler scheduler;

	@Autowired
	JdbcTemplate jdbcTemplate;

	@Autowired
	StringRedisTemplate redis;

	// ---------- HTTP ----------

	@Test
	void http200IsUp() throws Exception {
		CheckRequestMessage request = request(101, MonitorType.HTTP, server.url("/ok"), 5);
		send(request);
		ConsumerRecord<String, String> record = awaitRecord(request.requestId(), Duration.ofSeconds(20));
		CheckResultMessage result = this.jsonMapper.readValue(record.value(), CheckResultMessage.class);

		assertThat(record.key()).isEqualTo("101");
		assertThat(result.requestId()).isEqualTo(request.requestId());
		assertThat(result.monitorId()).isEqualTo(101L);
		assertThat(result.type()).isEqualTo(MonitorType.HTTP);
		assertThat(result.success()).isTrue();
		assertThat(result.statusCode()).isEqualTo(200);
		assertThat(result.failureReason()).isNull();
		assertThat(result.errorMessage()).isNull();
		assertThat(result.responseTimeMs()).isGreaterThanOrEqualTo(0);
		assertThat(result.scheduledAt().toInstant()).isEqualTo(request.scheduledAt().toInstant());
		// 지시서와 같은 시간대 표기 (UTC "Z"로 바뀌지 않음)
		assertThat((String) JsonPath.read(record.value(), "$.scheduledAt"))
			.endsWith(request.scheduledAt().getOffset().getId());
		assertThat(result.checkedAt()).isNotNull();
		// JSON 필드 이름 (5단계 결과처리기와의 약속)
		assertThat((Object) JsonPath.read(record.value(), "$.failureReason")).isNull();
		assertThat((Integer) JsonPath.read(record.value(), "$.statusCode")).isEqualTo(200);
	}

	@Test
	void http500IsDownWithUnexpectedStatus() throws Exception {
		CheckResultMessage result = check(request(102, MonitorType.HTTP, server.url("/error"), 5));
		assertThat(result.success()).isFalse();
		assertThat(result.statusCode()).isEqualTo(500);
		assertThat(result.failureReason()).isEqualTo(FailureReason.UNEXPECTED_STATUS);
		assertThat(result.errorMessage()).contains("500");
	}

	@Test
	void slowResponseIsTimeoutWithinTimeout() throws Exception {
		CheckResultMessage result = check(request(103, MonitorType.HTTP, server.url("/slow?ms=4000"), 1));
		assertThat(result.success()).isFalse();
		assertThat(result.failureReason()).isEqualTo(FailureReason.TIMEOUT);
		assertThat(result.responseTimeMs()).isLessThan(1500); // 응답(4초)을 기다리지 않고 1초 제한에서 끝냄
	}

	@Test
	void redirectIsNotFollowed() throws Exception {
		int before = server.hits("/target");
		CheckResultMessage result = check(request(104, MonitorType.HTTP, server.url("/redirect"), 5));
		assertThat(result.success()).isFalse();
		assertThat(result.statusCode()).isEqualTo(302);
		assertThat(result.failureReason()).isEqualTo(FailureReason.UNEXPECTED_STATUS);

		// 범위를 200~399로 넓히면 3xx도 UP. 그래도 목적지(/target)로는 가지 않는다
		CheckResultMessage widened = check(request(104, MonitorType.HTTP, server.url("/redirect"), 5, 200, 399));
		assertThat(widened.success()).isTrue();
		assertThat(widened.statusCode()).isEqualTo(302);
		assertThat(server.hits("/target")).isEqualTo(before);
	}

	@Test
	void unknownHostIsDnsFailure() throws Exception {
		CheckResultMessage result = check(request(105, MonitorType.HTTP, "http://no-such-host.invalid/", 5));
		assertThat(result.success()).isFalse();
		assertThat(result.failureReason()).isEqualTo(FailureReason.DNS_FAILURE);
	}

	// ---------- TCP ----------

	@Test
	void tcpOpenPortIsUpClosedPortIsRefused() throws Exception {
		CheckResultMessage open = check(request(201, MonitorType.TCP, "127.0.0.1:" + server.port(), 5));
		assertThat(open.success()).isTrue();
		assertThat(open.statusCode()).isNull();

		int closedPort;
		try (ServerSocket socket = new ServerSocket(0)) {
			closedPort = socket.getLocalPort();
		}
		CheckResultMessage closed = check(request(202, MonitorType.TCP, "127.0.0.1:" + closedPort, 5));
		assertThat(closed.success()).isFalse();
		assertThat(closed.failureReason()).isEqualTo(FailureReason.CONNECTION_REFUSED);
	}

	// ---------- PING ----------

	@Test
	void pingLoopback() throws Exception {
		CheckResultMessage result = check(request(301, MonitorType.PING, "127.0.0.1", 3));
		// ping 명령을 쓸 수 없는 환경이면 건너뜀. 그때도 UP이 아니라 PING_UNAVAILABLE이어야 한다
		assumeTrue(result.failureReason() != FailureReason.PING_UNAVAILABLE, "이 환경에서는 ping 사용 불가");
		assertThat(result.success()).as("결과: %s", result).isTrue();
	}

	// ---------- 동시 처리 ----------

	@Test
	void slowTargetDoesNotDelayOtherMonitors() throws Exception {
		CheckRequestMessage slow = request(401, MonitorType.HTTP, server.url("/slow?ms=8000"), 5);
		send(slow);
		long sentAt = System.nanoTime();
		List<CheckRequestMessage> fast = new ArrayList<>();
		for (long id = 402; id <= 409; id++) {
			CheckRequestMessage request = request(id, MonitorType.HTTP, server.url("/ok"), 5);
			fast.add(request);
			send(request);
		}

		for (CheckRequestMessage request : fast) {
			assertThat(awaitResult(request, Duration.ofSeconds(10)).success()).isTrue();
		}
		// 빠른 8개가 모두 3초 안에 끝남 = 느린 대상(5초 제한)을 기다리지 않았다
		assertThat(Duration.ofNanos(System.nanoTime() - sentAt)).isLessThan(Duration.ofSeconds(3));

		CheckResultMessage slowResult = awaitResult(slow, Duration.ofSeconds(20));
		assertThat(slowResult.failureReason()).isEqualTo(FailureReason.TIMEOUT);
	}

	// ---------- 건너뛰기 ----------

	@Test
	void malformedMessageIsSkippedAndNextIsProcessed() throws Exception {
		sendRaw("501", "{이건 JSON이 아님");
		sendRaw("501", "{\"monitorId\":501}"); // 필수 값 누락
		CheckResultMessage result = check(request(501, MonitorType.HTTP, server.url("/ok"), 5));
		assertThat(result.success()).isTrue();
	}

	@Test
	void staleRequestIsSkippedAndNextIsProcessed() throws Exception {
		CheckRequestMessage fresh = request(502, MonitorType.HTTP, server.url("/ok"), 5);
		CheckRequestMessage stale = new CheckRequestMessage("stale-" + fresh.requestId(), 502L, MonitorType.HTTP,
				server.url("/ok"), 5, null, null, fresh.scheduledAt().minusMinutes(5));
		send(stale); // 같은 키 → 같은 파티션에서 fresh보다 앞
		CheckResultMessage result = check(fresh);
		assertThat(result.success()).isTrue();

		List<ConsumerRecord<String, String>> all = this.results.drain(Duration.ofSeconds(1));
		assertThat(all).noneMatch(r -> r.value().contains(stale.requestId()));
	}

	// ---------- 끝까지 흐름 ----------

	@Test
	void endToEndRegisterScheduleCheckReport() throws Exception {
		this.jdbcTemplate.update("DELETE FROM monitor");
		this.redis.delete(List.of(MonitorScheduleStore.KEY, CheckScheduler.LOCK_KEY));
		try (TopicReader requests = new TopicReader(this.kafka.getBootstrapServers(), KafkaTopics.CHECK_REQUEST)) {
			long id = this.monitorService
				.create(new MonitorRequest("로컬 서버", MonitorType.HTTP, server.url("/ok"), 30, 5, null, null, null))
				.id();

			assertThat(this.scheduler.runOnce().published()).isEqualTo(1);

			ConsumerRecord<String, String> sent = requests.await(r -> r.key().equals(Long.toString(id)),
					Duration.ofSeconds(10))
				.orElseThrow();
			String requestId = JsonPath.read(sent.value(), "$.requestId");
			ConsumerRecord<String, String> reported = awaitRecord(requestId, Duration.ofSeconds(20));

			assertThat(reported.key()).isEqualTo(Long.toString(id));
			CheckResultMessage result = this.jsonMapper.readValue(reported.value(), CheckResultMessage.class);
			assertThat(result.requestId()).isEqualTo(requestId);
			assertThat(result.success()).isTrue();
			Map<String, Long> perRequest = this.results.drain(Duration.ofMillis(500))
				.stream()
				.filter(r -> r.value().contains(requestId))
				.collect(Collectors.groupingBy(r -> requestId, Collectors.counting()));
			assertThat(perRequest).containsEntry(requestId, 1L); // check.result에 정확히 1건
		}
	}

}
