package com.bocho.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.kafka.KafkaContainer;

import com.bocho.TestcontainersConfiguration;
import com.bocho.check.message.FailureReason;
import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.config.KafkaTopics;
import com.bocho.monitor.MonitorService;
import com.bocho.monitor.MonitorStatus;
import com.bocho.monitor.MonitorType;
import com.bocho.monitor.dto.MonitorRequest;
import com.bocho.schedule.CheckScheduler;
import com.bocho.schedule.MonitorScheduleStore;
import com.bocho.worker.TopicReader;

import tools.jackson.databind.json.JsonMapper;

/**
 * 끝까지 흐름: 모니터 등록 → 스케줄러 → 워커(닫힌 포트 확인) → 결과처리기 → 3번째 실패에 DOWN 이벤트.
 * 주기(최소 30초)를 기다리지 않도록 스케줄러를 직접 실행하고, 매 회차 "지금 확인"으로 다시 잡는다.
 */
@SpringBootTest(properties = { "bocho.scheduler.enabled=false", "bocho.worker.enabled=true",
		"bocho.processor.enabled=true" })
@Import(TestcontainersConfiguration.class)
class ProcessorEndToEndTests {

	@Autowired
	MonitorService monitorService;

	@Autowired
	CheckScheduler scheduler;

	@Autowired
	MonitorScheduleStore scheduleStore;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	KafkaContainer kafka;

	@Autowired
	JsonMapper jsonMapper;

	@Test
	void closedPortTurnsDownAfterThreeChecks() throws Exception {
		int closedPort;
		try (ServerSocket socket = new ServerSocket(0)) {
			closedPort = socket.getLocalPort();
		}
		try (TopicReader events = new TopicReader(this.kafka.getBootstrapServers(),
				KafkaTopics.MONITOR_STATUS_CHANGED)) {
			long id = this.monitorService
				.create(new MonitorRequest("닫힌 포트", MonitorType.TCP, "127.0.0.1:" + closedPort, 30, 2, null, null,
						null))
				.id();

			for (int round = 1; round <= 3; round++) {
				if (round > 1) {
					this.scheduleStore.schedule(id, System.currentTimeMillis()); // 다음 주기를 앞당김
					Thread.sleep(5); // 예정 시각이 앞 회차와 겹치지 않게
				}
				assertThat(this.scheduler.runOnce().published()).isEqualTo(1);
				awaitResults(id, round);
				if (round < 3) {
					assertThat(status(id)).isNotEqualTo(MonitorStatus.DOWN);
				}
			}

			ConsumerRecord<String, String> record = events
				.await(r -> r.key().equals(Long.toString(id)), Duration.ofSeconds(20))
				.orElseThrow(() -> new AssertionError("monitor.status-changed에 DOWN 이벤트가 오지 않음"));
			MonitorStatusChangedMessage event = this.jsonMapper.readValue(record.value(),
					MonitorStatusChangedMessage.class);
			assertThat(event.currentStatus()).isEqualTo(MonitorStatus.DOWN);
			assertThat(event.failureReason()).isEqualTo(FailureReason.CONNECTION_REFUSED);
			assertThat(event.monitorName()).isEqualTo("닫힌 포트");
			assertThat(status(id)).isEqualTo(MonitorStatus.DOWN);
			assertThat(this.jdbc.queryForObject("SELECT COUNT(*) FROM incident WHERE monitor_id = ? AND ended_at IS NULL",
					Long.class, id))
				.isEqualTo(1);

			List<ConsumerRecord<String, String>> all = events.drain(Duration.ofSeconds(2));
			assertThat(all).filteredOn(r -> r.key().equals(Long.toString(id))).hasSize(1);
		}
	}

	private void awaitResults(long id, int expected) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		while (System.nanoTime() < deadline) {
			Long count = this.jdbc.queryForObject("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", Long.class,
					id);
			if (count != null && count >= expected) {
				return;
			}
			Thread.sleep(200);
		}
		throw new AssertionError("check_result가 " + expected + "건이 되지 않음");
	}

	private MonitorStatus status(long id) {
		return MonitorStatus.valueOf(this.jdbc.queryForObject("SELECT status FROM monitor WHERE id = ?", String.class, id));
	}

}
