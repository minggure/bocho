package com.bocho.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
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
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.kafka.KafkaContainer;

import com.bocho.TestcontainersConfiguration;
import com.bocho.check.message.CheckResultMessage;
import com.bocho.check.message.FailureReason;
import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.config.KafkaTopics;
import com.bocho.monitor.MonitorService;
import com.bocho.monitor.MonitorStatus;
import com.bocho.monitor.MonitorType;
import com.bocho.monitor.dto.MonitorRequest;
import com.bocho.monitor.dto.MonitorResponse;
import com.bocho.query.DashboardService;
import com.bocho.schedule.MutableClock;
import com.bocho.worker.TopicReader;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 결과처리기 테스트. 판정은 {@link ResultProcessor#process}를 직접 불러 순서를 정확히 맞춘다
 * (Kafka 소비 경로는 {@link #listenerSkipsMalformedAndStoresDuplicateOnce()}에서 따로 확인).
 * 아웃박스 중계는 자동 실행 주기를 1시간으로 늘려 두고 테스트가 직접 {@code relay()}를 부른다.
 */
@SpringBootTest(properties = { "bocho.scheduler.enabled=false", "bocho.processor.enabled=true",
		"bocho.processor.outbox-interval-ms=3600000", "bocho.processor.retention-chunk-size=2" })
@Import(TestcontainersConfiguration.class)
class ProcessorTests {

	static final Instant T0 = Instant.parse("2026-12-09T01:00:00Z"); // 한국 시각 10:00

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
	CheckResultStore store;

	@Autowired
	StatusTransitioner transitioner;

	@Autowired
	StatusEventRelay relay;

	@Autowired
	CheckResultRetention retention;

	@Autowired
	FailureCounter counter;

	@Autowired
	ProcessorProperties properties;

	@Autowired
	ProcessorStats stats;

	@Autowired
	MonitorService monitorService;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	KafkaTemplate<String, String> kafkaTemplate;

	@Autowired
	KafkaContainer kafka;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	DashboardService dashboardService;

	TopicReader events;

	/** 결과마다 예정 시각을 1분씩 늘린다 (테스트 안에서 순서가 분명하게) */
	final AtomicLong minute = new AtomicLong();

	@BeforeEach
	void setUp() {
		this.clock.set(T0);
		this.events = new TopicReader(this.kafka.getBootstrapServers(), KafkaTopics.MONITOR_STATUS_CHANGED);
		this.relay.relay(); // 이전 테스트가 남긴 아웃박스 비우기
	}

	@AfterEach
	void tearDown() {
		this.events.close();
	}

	// ---------- 판정 규칙 ----------

	@Test
	void threeConsecutiveFailuresTurnDownOnceAndOneSuccessRecovers() {
		long id = createMonitor("배차 ERP");
		process(success(id)); // UNKNOWN → UP (이벤트 없음)
		process(failure(id, FailureReason.TIMEOUT));
		process(failure(id, FailureReason.TIMEOUT));
		assertThat(status(id)).isEqualTo(MonitorStatus.UP); // 2번은 아직 UP

		CheckResultMessage third = failure(id, FailureReason.TIMEOUT);
		process(third);
		assertThat(status(id)).isEqualTo(MonitorStatus.DOWN);
		Map<String, Object> incident = this.jdbc.queryForMap("SELECT * FROM incident WHERE monitor_id = ?", id);
		assertThat(incident.get("ended_at")).isNull();
		assertThat(incident.get("failure_reason")).isEqualTo("TIMEOUT");
		assertThat(incident.get("started_at")).isEqualTo(local(third.checkedAt()));

		// 보낼 JSON의 시각은 앱 시간대(+09:00). 워커가 UTC("Z")로 보낸 확인 시각을 바꿔 넣음
		// (읽을 때 Jackson이 UTC로 바꾸므로 역직렬화 전의 원문으로 확인)
		assertThat(this.jdbc.queryForObject("SELECT payload FROM status_event_outbox WHERE monitor_id = ?",
				String.class, id))
			.contains("\"changedAt\":\"" + third.checkedAt().atZoneSameInstant(SEOUL).toOffsetDateTime() + "\"");
		List<MonitorStatusChangedMessage> down = publishedEvents(id);
		assertThat(down).hasSize(1);
		MonitorStatusChangedMessage event = down.get(0);
		assertThat(event.monitorName()).isEqualTo("배차 ERP");
		assertThat(event.previousStatus()).isEqualTo(MonitorStatus.UP);
		assertThat(event.currentStatus()).isEqualTo(MonitorStatus.DOWN);
		assertThat(event.failureReason()).isEqualTo(FailureReason.TIMEOUT);
		assertThat(event.errorMessage()).isEqualTo("실패");
		assertThat(event.incidentId()).isEqualTo(((Number) incident.get("id")).longValue());
		assertThat(event.changedAt().toInstant()).isEqualTo(third.checkedAt().toInstant());
		assertThat(event.downtimeSeconds()).isNull();
		assertThat(event.eventId()).isNotBlank();

		// DOWN 중 실패가 계속돼도 이벤트 없음
		process(failure(id, FailureReason.TIMEOUT));
		process(failure(id, FailureReason.CONNECTION_REFUSED));
		assertThat(publishedEvents(id)).isEmpty();
		assertThat(count("SELECT COUNT(*) FROM incident WHERE monitor_id = ?", id)).isEqualTo(1);

		// 성공 1번 → 복구. 지속 시간 = 3번째 실패(장애 시작) ~ 복구 확인 = 3분 (결과 간격 1분)
		CheckResultMessage ok = success(id);
		process(ok);
		assertThat(status(id)).isEqualTo(MonitorStatus.UP);
		assertThat(this.jdbc.queryForObject("SELECT ended_at FROM incident WHERE monitor_id = ?", LocalDateTime.class,
				id))
			.isEqualTo(local(ok.checkedAt()));
		List<MonitorStatusChangedMessage> up = publishedEvents(id);
		assertThat(up).hasSize(1);
		assertThat(up.get(0).previousStatus()).isEqualTo(MonitorStatus.DOWN);
		assertThat(up.get(0).currentStatus()).isEqualTo(MonitorStatus.UP);
		assertThat(up.get(0).incidentId()).isEqualTo(event.incidentId());
		assertThat(up.get(0).downtimeSeconds()).isEqualTo(180L);
		assertThat(up.get(0).failureReason()).isNull();
		assertThat(up.get(0).eventId()).isNotEqualTo(event.eventId());

		// 상태 변경 시각·마지막 확인 시각 (API 응답)
		MonitorResponse response = this.monitorService.get(id);
		assertThat(response.statusChangedAt()).isEqualTo(local(ok.checkedAt()));
		assertThat(response.lastCheckedAt()).isEqualTo(local(ok.checkedAt()));
		assertThat(redisFails(id)).isEqualTo("0");
	}

	@Test
	void unknownFailuresAlsoTurnDownWithPreviousUnknown() {
		long id = createMonitor("처음부터 꺼진 서버");
		process(failure(id, FailureReason.CONNECTION_REFUSED), failure(id, FailureReason.CONNECTION_REFUSED));
		assertThat(status(id)).isEqualTo(MonitorStatus.UNKNOWN);
		process(failure(id, FailureReason.CONNECTION_REFUSED));
		assertThat(status(id)).isEqualTo(MonitorStatus.DOWN);
		List<MonitorStatusChangedMessage> events = publishedEvents(id);
		assertThat(events).singleElement()
			.satisfies(e -> assertThat(e.previousStatus()).isEqualTo(MonitorStatus.UNKNOWN));
	}

	@Test
	void firstSuccessIsUpWithoutEvent() {
		long id = createMonitor("새 모니터");
		CheckResultMessage ok = success(id);
		process(ok);
		assertThat(status(id)).isEqualTo(MonitorStatus.UP);
		assertThat(this.monitorService.get(id).statusChangedAt()).isEqualTo(local(ok.checkedAt()));
		assertThat(publishedEvents(id)).isEmpty();
		assertThat(count("SELECT COUNT(*) FROM incident WHERE monitor_id = ?", id)).isZero();
	}

	@Test
	void successResetsFailureCount() {
		long id = createMonitor("흔들리는 서버");
		process(success(id), failure(id, FailureReason.TIMEOUT), failure(id, FailureReason.TIMEOUT), success(id),
				failure(id, FailureReason.TIMEOUT), failure(id, FailureReason.TIMEOUT));
		assertThat(status(id)).isEqualTo(MonitorStatus.UP); // 연속 3번이 아니므로 DOWN 아님
		assertThat(redisFails(id)).isEqualTo("2");
	}

	@Test
	void blockedAddressCountsAsFailure() {
		long id = createMonitor("막힌 주소");
		process(failure(id, FailureReason.BLOCKED_ADDRESS), failure(id, FailureReason.BLOCKED_ADDRESS),
				failure(id, FailureReason.BLOCKED_ADDRESS));
		assertThat(status(id)).isEqualTo(MonitorStatus.DOWN);
	}

	@Test
	void sameRequestIdTwiceIsStoredAndCountedOnce() {
		long id = createMonitor("중복");
		CheckResultMessage fail = failure(id, FailureReason.TIMEOUT);
		process(fail, fail); // 같은 묶음 안의 중복
		process(fail); // 다른 묶음으로 또 옴 (at-least-once 재전달)
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE request_id = ?", fail.requestId())).isEqualTo(1);
		assertThat(redisFails(id)).isEqualTo("1");
	}

	@Test
	void olderScheduledAtIsStoredButNotJudged() {
		long id = createMonitor("늦게 온 결과");
		process(success(id));
		CheckResultMessage late1 = failure(id, FailureReason.TIMEOUT);
		CheckResultMessage late2 = failure(id, FailureReason.TIMEOUT);
		CheckResultMessage late3 = failure(id, FailureReason.TIMEOUT);
		process(success(id)); // 더 나중 예정 시각의 성공이 먼저 판정됨
		process(late1);
		process(late2, late3);
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", id)).isEqualTo(5); // 저장은 됨
		assertThat(status(id)).isEqualTo(MonitorStatus.UP); // 판정은 안 바뀜
		assertThat(redisFails(id)).isEqualTo("0");
	}

	@Test
	void resultsInOneBatchAreJudgedInScheduledOrder() {
		long id = createMonitor("순서");
		CheckResultMessage f1 = failure(id, FailureReason.TIMEOUT);
		CheckResultMessage f2 = failure(id, FailureReason.TIMEOUT);
		CheckResultMessage f3 = failure(id, FailureReason.TIMEOUT);
		process(f3, f1, f2); // 묶음 안에서 순서가 섞여 와도 예정 시각 순으로 센다
		assertThat(status(id)).isEqualTo(MonitorStatus.DOWN);
	}

	@Test
	void pingUnavailableIsStoredButNeverJudged() {
		long id = createMonitor("PING 불가");
		for (int i = 0; i < 5; i++) {
			process(failure(id, FailureReason.PING_UNAVAILABLE));
		}
		assertThat(status(id)).isEqualTo(MonitorStatus.UNKNOWN);
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", id)).isEqualTo(5);
		assertThat(this.redis.hasKey(FailureCounter.KEY_PREFIX + id)).isFalse();
		assertThat(publishedEvents(id)).isEmpty();
	}

	@Test
	void pausedAndDeletedMonitorsAreSkipped() {
		long paused = createMonitor("정지");
		this.monitorService.pause(paused);
		process(failure(paused, FailureReason.TIMEOUT), failure(paused, FailureReason.TIMEOUT),
				failure(paused, FailureReason.TIMEOUT));
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", paused)).isZero();
		assertThat(status(paused)).isEqualTo(MonitorStatus.UNKNOWN);

		long deleted = createMonitor("삭제");
		this.monitorService.delete(deleted);
		process(failure(deleted, FailureReason.TIMEOUT)); // 오류 없이 건너뜀
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", deleted)).isZero();
	}

	@Test
	void resultForMonitorDeletedRightBeforeInsertIsIgnoredWithoutError() {
		// 모니터 조회와 INSERT 사이에 삭제된 경우: FK 위반 행은 INSERT IGNORE가 건너뛴다
		long id = createMonitor("방금 삭제");
		this.monitorService.delete(id);
		assertThat(this.store.save(List.of(failure(id, FailureReason.TIMEOUT)))).isZero();
	}

	@Test
	void deletingMonitorCascadesResultsAndIncidents() {
		long id = createMonitor("지울 모니터");
		process(failure(id, FailureReason.TIMEOUT), failure(id, FailureReason.TIMEOUT),
				failure(id, FailureReason.TIMEOUT));
		assertThat(count("SELECT COUNT(*) FROM incident WHERE monitor_id = ?", id)).isEqualTo(1);
		this.monitorService.delete(id);
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", id)).isZero();
		assertThat(count("SELECT COUNT(*) FROM incident WHERE monitor_id = ?", id)).isZero();
		assertThat(this.redis.hasKey(FailureCounter.KEY_PREFIX + id)).isFalse();
		assertThat(publishedEvents(id)).hasSize(1); // 삭제 전에 만든 DOWN 이벤트는 그대로 나간다
	}

	@Test
	void pauseResumeAndTargetChangeResetFailureCount() {
		long id = createMonitor("초기화");
		process(failure(id, FailureReason.TIMEOUT), failure(id, FailureReason.TIMEOUT));
		this.monitorService.pause(id);
		assertThat(this.redis.hasKey(FailureCounter.KEY_PREFIX + id)).isFalse();
		this.monitorService.resume(id);

		process(failure(id, FailureReason.TIMEOUT), failure(id, FailureReason.TIMEOUT));
		this.monitorService.update(id, request("초기화", "127.0.0.1:2"));
		assertThat(this.redis.hasKey(FailureCounter.KEY_PREFIX + id)).isFalse();

		process(failure(id, FailureReason.TIMEOUT), failure(id, FailureReason.TIMEOUT));
		this.monitorService.update(id, request("이름만 바꿈", "127.0.0.1:2")); // 이름만 바꾸면 유지
		assertThat(redisFails(id)).isEqualTo("2");
		assertThat(status(id)).isEqualTo(MonitorStatus.UNKNOWN);
	}

	@Test
	void monitorUpdateDoesNotOverwriteStatusWrittenByProcessor() {
		long id = createMonitor("덮어쓰기");
		process(success(id));
		this.monitorService.update(id, request("덮어쓰기2", "127.0.0.1:1"));
		assertThat(status(id)).isEqualTo(MonitorStatus.UP);
	}

	// ---------- 동시성 ----------

	@Test
	void sameBatchProcessedConcurrentlyProducesExactlyOneDownEvent() throws Exception {
		// 리밸런스·앱 2대 상황: 같은 보고서 묶음이 여러 곳에서 동시에 처리됨
		long id = createMonitor("동시");
		process(success(id));
		List<CheckResultMessage> batch = List.of(failure(id, FailureReason.TIMEOUT),
				failure(id, FailureReason.TIMEOUT), failure(id, FailureReason.TIMEOUT));
		runConcurrently(8, () -> this.processor.process(batch));

		assertThat(status(id)).isEqualTo(MonitorStatus.DOWN);
		assertThat(count("SELECT COUNT(*) FROM incident WHERE monitor_id = ?", id)).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", id)).isEqualTo(4);
		assertThat(publishedEvents(id)).hasSize(1);
	}

	@Test
	void concurrentTransitionsOpenOneIncident() throws Exception {
		// 판정 결과 DOWN을 여러 스레드가 동시에 DB에 반영하려 해도 하나만 성공
		long id = createMonitor("동시 전이");
		CheckResultStore.MonitorSnapshot snapshot = this.store.loadMonitors(List.of(id)).get(id);
		CheckResultMessage fail = failure(id, FailureReason.TIMEOUT);
		List<MonitorStatusChangedMessage> made = java.util.Collections.synchronizedList(new ArrayList<>());
		runConcurrently(10, () -> {
			MonitorStatusChangedMessage event = this.transitioner.markDown(snapshot, fail);
			if (event != null) {
				made.add(event);
			}
		});
		assertThat(made).hasSize(1);
		assertThat(count("SELECT COUNT(*) FROM incident WHERE monitor_id = ?", id)).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM status_event_outbox WHERE monitor_id = ?", id)).isEqualTo(1);
	}

	// ---------- 이벤트 유실 방지 (아웃박스) ----------

	@Test
	void eventIsKeptInOutboxWhileKafkaIsDownAndSentLater() {
		long id = createMonitor("Kafka 장애");
		Map<String, Object> config = Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "127.0.0.1:1",
				ProducerConfig.MAX_BLOCK_MS_CONFIG, 1000, ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
				StringSerializer.class, ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
		DefaultKafkaProducerFactory<String, String> brokenFactory = new DefaultKafkaProducerFactory<>(config);
		StatusEventRelay brokenRelay = new StatusEventRelay(this.jdbc, this.transaction,
				new KafkaTemplate<>(brokenFactory), this.properties, this.stats);
		try {
			process(failure(id, FailureReason.TIMEOUT), failure(id, FailureReason.TIMEOUT),
					failure(id, FailureReason.TIMEOUT));
			assertThat(status(id)).isEqualTo(MonitorStatus.DOWN); // DB는 이미 바뀜

			assertThat(brokenRelay.relay()).isZero(); // Kafka에 닿지 못함
			assertThat(count("SELECT COUNT(*) FROM status_event_outbox WHERE monitor_id = ?", id)).isEqualTo(1);

			// Kafka가 돌아오면(정상 중계) 이벤트가 나가고 아웃박스에서 지워진다
			assertThat(publishedEvents(id)).hasSize(1);
			assertThat(count("SELECT COUNT(*) FROM status_event_outbox WHERE monitor_id = ?", id)).isZero();
		}
		finally {
			brokenFactory.destroy();
		}
	}

	// ---------- 묶음 저장 ----------

	@Test
	void manyResultsAreInsertedWithOneStatementPerChunk() {
		long id = createMonitor("묶음");
		List<CheckResultMessage> many = new ArrayList<>();
		for (int i = 0; i < 200; i++) {
			many.add(success(id));
		}
		long before = comInsert();
		assertThat(this.store.save(many)).isEqualTo(200);
		// MySQL 서버가 센 INSERT 문장 수: 200행인데 1문장
		assertThat(comInsert() - before).isEqualTo(1);

		List<CheckResultMessage> more = new ArrayList<>();
		for (int i = 0; i < CheckResultStore.MAX_ROWS_PER_INSERT + 1; i++) {
			more.add(success(id));
		}
		before = comInsert();
		assertThat(this.store.save(more)).isEqualTo(501);
		assertThat(comInsert() - before).isEqualTo(2); // 500행씩 나눔 → 2문장
	}

	// ---------- 30일 보관 ----------

	@Test
	void retentionDeletesOnlyResultsOlderThan30DaysInChunks() {
		long id = createMonitor("보관");
		LocalDateTime now = LocalDateTime.now(this.clock);
		for (int i = 0; i < 5; i++) {
			insertResult(id, now.minusDays(31).minusMinutes(i));
		}
		insertResult(id, now.minusDays(29));
		insertResult(id, now.minusDays(30).plusMinutes(1)); // 경계: 30일이 아직 안 지남
		this.jdbc.update("INSERT INTO incident (monitor_id, started_at, ended_at) VALUES (?, ?, ?)", id,
				now.minusDays(100), now.minusDays(99));

		assertThat(this.retention.purge()).isEqualTo(5); // 2행씩 3번에 나눠 삭제 (chunk-size=2)
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE monitor_id = ?", id)).isEqualTo(2);
		assertThat(count("SELECT COUNT(*) FROM incident WHERE monitor_id = ?", id)).isEqualTo(1); // 장애 이력은 남음

		// 시간이 흐르면(Clock 조작) 나머지도 지워진다
		this.clock.advance(Duration.ofDays(2));
		assertThat(this.retention.purge()).isEqualTo(2);
	}

	// ---------- Kafka 소비 경로 ----------

	// ---------- 대시보드 캐시 무효화 (7단계) ----------

	/** 상태가 바뀌면(첫 UP, DOWN, 복구) 대시보드 캐시가 지워져 다음 요청이 새 상태를 계산한다 (5초를 기다리지 않음) */
	@Test
	void statusChangesEvictDashboardCacheImmediately() {
		long id = createMonitor("캐시 확인");
		this.redis.delete("bocho:dashboard");
		assertThat(this.dashboardService.dashboard().cacheHit()).isFalse();
		assertThat(this.dashboardService.dashboard().cacheHit()).isTrue();

		process(success(id)); // UNKNOWN → UP
		DashboardService.Result afterUp = this.dashboardService.dashboard();
		assertThat(afterUp.cacheHit()).isFalse();
		assertThat(dashboardField(afterUp, id, "status")).isEqualTo("UP");
		assertThat(this.dashboardService.dashboard().cacheHit()).isTrue();

		process(failure(id, FailureReason.TIMEOUT), failure(id, FailureReason.TIMEOUT));
		assertThat(this.dashboardService.dashboard().cacheHit()).isTrue(); // 실패 2번은 상태 변경 아님 → 캐시 유지

		process(failure(id, FailureReason.TIMEOUT)); // → DOWN
		DashboardService.Result afterDown = this.dashboardService.dashboard();
		assertThat(afterDown.cacheHit()).isFalse();
		assertThat(dashboardField(afterDown, id, "status")).isEqualTo("DOWN");
		assertThat(dashboardField(afterDown, id, "ongoingIncidentStartedAt")).isNotNull();

		this.dashboardService.dashboard();
		process(success(id)); // 복구
		DashboardService.Result afterRecovery = this.dashboardService.dashboard();
		assertThat(afterRecovery.cacheHit()).isFalse();
		assertThat(dashboardField(afterRecovery, id, "status")).isEqualTo("UP");
		assertThat(dashboardField(afterRecovery, id, "ongoingIncidentStartedAt")).isNull();
		publishedEvents(id);
	}

	static Object dashboardField(DashboardService.Result result, long id, String field) {
		List<Object> values = JsonPath.read(result.json(), "$.monitors[?(@.id == " + id + ")]." + field);
		assertThat(values).hasSize(1);
		return values.get(0);
	}

	@Test
	void listenerSkipsMalformedAndStoresDuplicateOnce() throws Exception {
		long id = createMonitor("리스너");
		CheckResultMessage ok = success(id);
		String json = this.jsonMapper.writeValueAsString(ok);
		send(id, "{ 깨진 JSON");
		send(id, "{\"monitorId\":" + id + "}"); // 필수 값 누락
		send(id, json);
		send(id, json); // 같은 보고서 두 번
		CheckResultMessage after = success(id);
		send(id, this.jsonMapper.writeValueAsString(after)); // 깨진 메시지 뒤의 정상 메시지도 처리된다

		long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		while (count("SELECT COUNT(*) FROM check_result WHERE request_id = ?", after.requestId()) == 0
				&& System.nanoTime() < deadline) {
			Thread.sleep(200);
		}
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE request_id = ?", after.requestId())).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM check_result WHERE request_id = ?", ok.requestId())).isEqualTo(1);
		assertThat(status(id)).isEqualTo(MonitorStatus.UP);
	}

	// ---------- 도우미 ----------

	long createMonitor(String name) {
		return this.monitorService.create(request(name, "127.0.0.1:1")).id();
	}

	static MonitorRequest request(String name, String target) {
		return new MonitorRequest(name, MonitorType.TCP, target, 60, 5, null, null, null);
	}

	CheckResultMessage success(long id) {
		return result(id, true, null);
	}

	CheckResultMessage failure(long id, FailureReason reason) {
		return result(id, false, reason);
	}

	CheckResultMessage result(long id, boolean success, FailureReason reason) {
		OffsetDateTime scheduledAt = OffsetDateTime.ofInstant(T0, SEOUL).plusMinutes(this.minute.incrementAndGet());
		// 워커처럼 확인 시각은 UTC("Z")로
		return new CheckResultMessage(UUID.randomUUID().toString(), id, MonitorType.TCP, success, null, 12, reason,
				success ? null : "실패", scheduledAt, scheduledAt.plusSeconds(1).withOffsetSameInstant(ZoneOffset.UTC));
	}

	void process(CheckResultMessage... results) {
		this.processor.process(List.of(results));
	}

	/** 아웃박스를 중계하고, 이 모니터의 이벤트를 모은다 (이번 호출에서 새로 받은 것만) */
	List<MonitorStatusChangedMessage> publishedEvents(long id) {
		this.relay.relay();
		List<ConsumerRecord<String, String>> all = this.events.drain(Duration.ofSeconds(2));
		List<MonitorStatusChangedMessage> mine = new ArrayList<>();
		for (ConsumerRecord<String, String> record : all) {
			if (record.key().equals(Long.toString(id)) && this.seen.add(record.offset() + "@" + record.partition())) {
				mine.add(this.jsonMapper.readValue(record.value(), MonitorStatusChangedMessage.class));
			}
		}
		return mine;
	}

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

	LocalDateTime local(OffsetDateTime time) {
		return time.atZoneSameInstant(SEOUL).toLocalDateTime();
	}

	long comInsert() {
		return Long.parseLong(this.jdbc.queryForObject("SHOW GLOBAL STATUS LIKE 'Com_insert'",
				(rs, n) -> rs.getString("Value")));
	}

	void insertResult(long id, LocalDateTime checkedAt) {
		this.jdbc.update("INSERT INTO check_result (monitor_id, request_id, success, response_time_ms, scheduled_at, "
				+ "checked_at, created_at) VALUES (?, ?, TRUE, 1, ?, ?, ?)", id, UUID.randomUUID().toString(), checkedAt,
				checkedAt, checkedAt);
	}

	void send(long id, String value) throws Exception {
		this.kafkaTemplate.send(KafkaTopics.CHECK_RESULT, Long.toString(id), value).get(10, TimeUnit.SECONDS);
	}

	static void runConcurrently(int threads, ThrowingRunnable task) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		try {
			CountDownLatch start = new CountDownLatch(1);
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					start.await();
					task.run();
					return null;
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(30, TimeUnit.SECONDS);
			}
		}
		finally {
			pool.shutdownNow();
		}
	}

	@FunctionalInterface
	interface ThrowingRunnable {

		void run() throws Exception;

	}

}
