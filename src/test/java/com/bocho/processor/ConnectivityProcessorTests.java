package com.bocho.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.kafka.KafkaContainer;

import com.bocho.TestcontainersConfiguration;
import com.bocho.check.message.CheckResultMessage;
import com.bocho.check.message.FailureReason;
import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.common.net.CheckTarget;
import com.bocho.common.net.TargetAddressPolicy;
import com.bocho.config.KafkaTopics;
import com.bocho.connectivity.ConnectivityMonitor;
import com.bocho.connectivity.ConnectivityStatus;
import com.bocho.monitor.MonitorService;
import com.bocho.monitor.MonitorStatus;
import com.bocho.monitor.MonitorType;
import com.bocho.monitor.dto.MonitorRequest;
import com.bocho.query.DashboardService;
import com.bocho.schedule.MutableClock;
import com.bocho.worker.ReferenceProbe;
import com.bocho.worker.TopicReader;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 내 쪽 끊김(LOST) 동안의 판정. 끊김 감지의 자동 확인은 1시간에 한 번으로 늘려 두고, 테스트가 {@link ConnectivityMonitor#record}로
 * 확인 결과를 직접 넣어 LOST·OK를 만든다. 기준 대상은 내부 주소(127.0.0.1)이고, 일반 모니터의 내부 주소 차단은 켜 둔다(false).
 */
@SpringBootTest(properties = { "bocho.scheduler.enabled=false", "bocho.processor.enabled=true",
		"bocho.processor.outbox-interval-ms=3600000", "bocho.connectivity.check-interval-ms=3600000",
		"bocho.connectivity.reference-targets=127.0.0.1:1,127.0.0.1:2", "bocho.security.allow-private-targets=false" })
@Import(TestcontainersConfiguration.class)
class ConnectivityProcessorTests {

	static final Instant T0 = Instant.parse("2026-12-10T01:00:00Z");

	static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	@TestConfiguration(proxyBeanMethods = false)
	static class ClockTestConfiguration {

		@Bean
		@Primary
		MutableClock testClock() {
			return new MutableClock(T0, SEOUL);
		}

	}

	@Autowired
	MutableClock clock;

	@Autowired
	ResultProcessor processor;

	@Autowired
	StatusEventRelay relay;

	@Autowired
	ConnectivityMonitor connectivity;

	@Autowired
	ReferenceProbe probe;

	@Autowired
	TargetAddressPolicy addressPolicy;

	@Autowired
	MonitorService monitorService;

	@Autowired
	DashboardService dashboardService;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	KafkaContainer kafka;

	@Autowired
	JsonMapper jsonMapper;

	TopicReader events;

	final AtomicLong minute = new AtomicLong();

	@BeforeEach
	void setUp() {
		this.clock.set(T0);
		this.connectivity.record(true); // OK에서 시작
		this.events = new TopicReader(this.kafka.getBootstrapServers(), KafkaTopics.MONITOR_STATUS_CHANGED);
		this.relay.relay();
	}

	@AfterEach
	void tearDown() {
		this.connectivity.record(true);
		this.events.close();
	}

	@Test
	void lostHoldsFailuresButRecoveriesStillWorkAndCountsRestartAfterOk() {
		long a = createMonitor("웹 서버 1호기");
		long b = createMonitor("웹 서버 2호기 (이미 장애)");
		process(success(a), failure(a), failure(a)); // A: 실패 2번 쌓임
		process(failure(b), failure(b), failure(b)); // B: DOWN
		assertThat(status(b)).isEqualTo(MonitorStatus.DOWN);
		assertThat(publishedEvents(b)).hasSize(1);
		assertThat(redisFails(a)).isEqualTo("2");
		this.dashboardService.dashboard();

		// 기준 대상 모두 실패 2번 → LOST. 들어가는 순간 모든 모니터의 연속 실패 수 0
		this.connectivity.record(false);
		assertThat(this.connectivity.current().status()).isEqualTo(ConnectivityStatus.OK); // 1번은 아직
		this.clock.advance(Duration.ofSeconds(10));
		this.connectivity.record(false);
		assertThat(this.connectivity.current().status()).isEqualTo(ConnectivityStatus.LOST);
		assertThat(this.connectivity.current().since()).isEqualTo(T0); // 첫 실패 시각부터
		assertThat(redisFails(a)).isNull();

		// 대시보드: 캐시가 지워져 바로 LOST
		DashboardService.Result dash = this.dashboardService.dashboard();
		assertThat(dash.cacheHit()).isFalse();
		assertThat((String) JsonPath.read(dash.json(), "$.connectivity.status")).isEqualTo("LOST");
		assertThat((String) JsonPath.read(dash.json(), "$.connectivity.since")).isEqualTo("2026-12-10T10:00:00+09:00");
		assertThat((List<String>) JsonPath.read(dash.json(), "$.connectivity.referenceTargets"))
			.containsExactly("127.0.0.1:1", "127.0.0.1:2");

		// LOST 동안: A 실패 5번 → 저장은 되지만 DOWN 아님, 이벤트 없음. B(이미 DOWN)는 DOWN 그대로
		long storedBefore = count("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", a);
		process(failure(a), failure(a), failure(a), failure(a), failure(a));
		process(failure(b));
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", a)).isEqualTo(storedBefore + 5);
		assertThat(status(a)).isEqualTo(MonitorStatus.UP);
		assertThat(status(b)).isEqualTo(MonitorStatus.DOWN);
		assertThat(publishedEvents(a)).isEmpty();
		assertThat(count("SELECT COUNT(*) FROM incident WHERE monitor_id = ?", a)).isZero();

		// LOST 동안에도 성공은 평소대로: B 복구
		process(success(b));
		assertThat(status(b)).isEqualTo(MonitorStatus.UP);
		assertThat(publishedEvents(b)).singleElement()
			.satisfies(e -> assertThat(e.currentStatus()).isEqualTo(MonitorStatus.UP));

		// OK 복귀 → 다시 셈. 끊김 전 2번이 남아 있었다면 1번에 DOWN이 됐겠지만, 0부터라 3번 필요
		this.connectivity.record(true);
		assertThat(this.connectivity.current().status()).isEqualTo(ConnectivityStatus.OK);
		assertThat((String) JsonPath.read(this.dashboardService.dashboard().json(), "$.connectivity.status"))
			.isEqualTo("OK");
		process(failure(a), failure(a));
		assertThat(status(a)).isEqualTo(MonitorStatus.UP);
		process(failure(a));
		assertThat(status(a)).isEqualTo(MonitorStatus.DOWN);
		assertThat(publishedEvents(a)).hasSize(1);
	}

	@Test
	void referenceTargetsBypassInternalAddressBlockButMonitorsDoNot() throws Exception {
		assertThat(this.addressPolicy.isBlockedLiteral("127.0.0.1")).isTrue(); // 일반 모니터는 지금처럼 막힘
		try (ServerSocket server = new ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress())) {
			boolean up = this.probe
				.probe(MonitorType.TCP, new CheckTarget("127.0.0.1", server.getLocalPort()), Duration.ofSeconds(2))
				.get(5, TimeUnit.SECONDS);
			assertThat(up).isTrue();
		}
		boolean refused = this.probe.probe(MonitorType.TCP, new CheckTarget("127.0.0.1", 1), Duration.ofSeconds(2))
			.get(5, TimeUnit.SECONDS);
		assertThat(refused).isFalse();
	}

	// ---------- 도우미 ----------

	long createMonitor(String name) {
		return this.monitorService.create(new MonitorRequest(name, MonitorType.TCP, "example.com:1", 60, 5, null, null, null))
			.id();
	}

	CheckResultMessage success(long id) {
		return result(id, true);
	}

	CheckResultMessage failure(long id) {
		return result(id, false);
	}

	CheckResultMessage result(long id, boolean success) {
		OffsetDateTime scheduledAt = OffsetDateTime.ofInstant(T0, SEOUL).plusMinutes(this.minute.incrementAndGet());
		return new CheckResultMessage(UUID.randomUUID().toString(), id, MonitorType.TCP, success, null, 12,
				success ? null : FailureReason.TIMEOUT, success ? null : "실패", scheduledAt,
				scheduledAt.plusSeconds(1).withOffsetSameInstant(ZoneOffset.UTC));
	}

	void process(CheckResultMessage... results) {
		this.processor.process(List.of(results));
	}

	List<MonitorStatusChangedMessage> publishedEvents(long id) {
		this.relay.relay();
		List<MonitorStatusChangedMessage> mine = new ArrayList<>();
		for (ConsumerRecord<String, String> record : this.events.drain(Duration.ofSeconds(2))) {
			if (record.key().equals(Long.toString(id)) && this.seen.add(record.partition() + "@" + record.offset())) {
				mine.add(this.jsonMapper.readValue(record.value(), MonitorStatusChangedMessage.class));
			}
		}
		return mine;
	}

	/** 이미 읽은 이벤트 (TopicReader는 매번 처음부터 다시 읽을 수 있다) */
	final java.util.Set<String> seen = new java.util.HashSet<>();

	MonitorStatus status(long id) {
		return MonitorStatus.valueOf(this.jdbc.queryForObject("SELECT status FROM monitor WHERE id = ?", String.class, id));
	}

	String redisFails(long id) {
		return (String) this.redis.opsForHash().get(FailureCounter.KEY_PREFIX + id, "fails");
	}

	long count(String sql, Object arg) {
		Long value = this.jdbc.queryForObject(sql, Long.class, arg);
		return (value != null) ? value : 0;
	}

}
