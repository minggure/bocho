package com.bocho.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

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
import org.testcontainers.kafka.KafkaContainer;

import com.bocho.TestcontainersConfiguration;
import com.bocho.monitor.MonitorRepository;
import com.bocho.monitor.MonitorService;
import com.bocho.monitor.MonitorType;
import com.bocho.monitor.dto.MonitorRequest;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 스케줄러 통합 테스트 (Testcontainers MySQL·Redis·Kafka).
 * 1초 자동 실행은 끄고(bocho.scheduler.enabled=false) {@link CheckScheduler#runOnce()}를 직접 부른다.
 * 시간은 {@link MutableClock}으로 멈춰 두고 필요할 때만 앞으로 돌린다.
 */
@SpringBootTest(properties = "bocho.scheduler.enabled=false")
@Import(TestcontainersConfiguration.class)
class CheckSchedulerTests {

	static final Instant T0 = Instant.parse("2026-12-08T01:00:00Z"); // 한국 시각 10:00

	@TestConfiguration(proxyBeanMethods = false)
	static class ClockTestConfiguration {

		@Bean
		@Primary
		MutableClock testClock() {
			return new MutableClock(T0, ZoneId.of("Asia/Seoul"));
		}

	}

	@Autowired
	MutableClock clock;

	@Autowired
	MonitorService monitorService;

	@Autowired
	MonitorRepository monitorRepository;

	@Autowired
	CheckScheduler scheduler;

	@Autowired
	MonitorScheduleStore scheduleStore;

	@Autowired
	ScheduleReconciler reconciler;

	@Autowired
	RedisLock lock;

	@Autowired
	SchedulerProperties properties;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	JdbcTemplate jdbcTemplate;

	@Autowired
	KafkaContainer kafka;

	CheckRequestConsumer consumer;

	@BeforeEach
	void setUp() {
		this.clock.set(T0);
		this.jdbcTemplate.update("DELETE FROM monitor");
		this.redis.delete(List.of(MonitorScheduleStore.KEY, CheckScheduler.LOCK_KEY));
		this.consumer = new CheckRequestConsumer(this.kafka.getBootstrapServers());
	}

	@AfterEach
	void tearDown() {
		this.consumer.close();
	}

	@Test
	void registeredMonitorIsPublishedImmediatelyWithoutWebhook() {
		long id = create("블로그", 30, "https://discord.com/api/webhooks/123/SecretToken");
		assertThat(this.scheduleStore.scoreOf(id)).isEqualTo(T0.toEpochMilli());

		CheckScheduler.TickResult result = this.scheduler.runOnce();

		assertThat(result.published()).isEqualTo(1);
		List<ConsumerRecord<String, String>> records = this.consumer.poll(1, Duration.ofSeconds(10), Duration.ZERO);
		assertThat(records).hasSize(1);
		ConsumerRecord<String, String> record = records.get(0);
		assertThat(record.key()).isEqualTo(Long.toString(id));
		String json = record.value();
		assertThat(((Number) JsonPath.read(json, "$.monitorId")).longValue()).isEqualTo(id);
		assertThat((String) JsonPath.read(json, "$.type")).isEqualTo("HTTP");
		assertThat((String) JsonPath.read(json, "$.target")).isEqualTo("https://example.com/health");
		assertThat((Integer) JsonPath.read(json, "$.timeoutSeconds")).isEqualTo(5);
		assertThat((Integer) JsonPath.read(json, "$.expectedStatusMin")).isEqualTo(200);
		assertThat((Integer) JsonPath.read(json, "$.expectedStatusMax")).isEqualTo(299);
		assertThat((String) JsonPath.read(json, "$.requestId")).hasSize(36);
		assertThat((String) JsonPath.read(json, "$.scheduledAt")).isEqualTo("2026-12-08T10:00:00+09:00");
		assertThat(json.toLowerCase()).doesNotContain("discord").doesNotContain("webhook").doesNotContain("secret");
		// 다음 체크 = 지금 + 30초
		assertThat(this.scheduleStore.scoreOf(id)).isEqualTo(T0.plusSeconds(30).toEpochMilli());
	}

	@Test
	void publishedAgainOnlyAfterInterval() {
		long id = create("블로그", 30, null);
		assertThat(this.scheduler.runOnce().published()).isEqualTo(1);

		this.clock.advance(Duration.ofSeconds(29));
		assertThat(this.scheduler.runOnce().published()).isZero();

		this.clock.advance(Duration.ofSeconds(1));
		assertThat(this.scheduler.runOnce().published()).isEqualTo(1);

		List<ConsumerRecord<String, String>> records = this.consumer.poll(2, Duration.ofSeconds(10), Duration.ofSeconds(1));
		assertThat(records).hasSize(2);
		assertThat((String) JsonPath.read(records.get(1).value(), "$.scheduledAt")).isEqualTo("2026-12-08T10:00:30+09:00");
		assertThat(records).allSatisfy(r -> assertThat(r.key()).isEqualTo(Long.toString(id)));
	}

	@Test
	void missedChecksAreNotBurstPublished() {
		long id = create("블로그", 30, null);
		this.clock.advance(Duration.ofMinutes(10)); // 10분 동안 스케줄러가 못 돌았다고 가정
		assertThat(this.scheduler.runOnce().published()).isEqualTo(1);
		assertThat(this.scheduler.runOnce().published()).isZero();
		// 밀린 20번을 몰아서 보내지 않고, 다음 체크는 "지금 + 주기"
		assertThat(this.scheduleStore.scoreOf(id)).isEqualTo(T0.plus(Duration.ofMinutes(10)).plusSeconds(30).toEpochMilli());
	}

	@Test
	void pauseAndDeleteStopPublishingAndResumePublishesImmediately() {
		long a = create("A", 30, null);
		long b = create("B", 30, null);
		assertThat(this.scheduler.runOnce().published()).isEqualTo(2);

		this.monitorService.pause(a);
		this.monitorService.delete(b);
		assertThat(this.scheduleStore.scoreOf(a)).isNull();
		assertThat(this.scheduleStore.scoreOf(b)).isNull();

		this.clock.advance(Duration.ofSeconds(30));
		assertThat(this.scheduler.runOnce().published()).isZero();

		this.monitorService.resume(a);
		assertThat(this.scheduleStore.scoreOf(a)).isEqualTo(this.clock.millis());
		assertThat(this.scheduler.runOnce().published()).isEqualTo(1);

		// 이미 활성인 모니터를 다시 재개해도 즉시 체크하지 않음 (기존 스케줄 유지)
		this.monitorService.resume(a);
		assertThat(this.scheduler.runOnce().published()).isZero();

		assertThat(this.consumer.poll(3, Duration.ofSeconds(10), Duration.ofSeconds(1))).hasSize(3);
	}

	@Test
	void intervalChangeReschedulesOtherChangesKeepSchedule() {
		long id = create("블로그", 30, null);
		this.scheduler.runOnce();
		long before = this.scheduleStore.scoreOf(id);

		this.monitorService.update(id, request("이름만 변경", 30, null));
		assertThat(this.scheduleStore.scoreOf(id)).isEqualTo(before);

		this.clock.advance(Duration.ofSeconds(5));
		this.monitorService.update(id, request("주기 변경", 120, null));
		assertThat(this.scheduleStore.scoreOf(id)).isEqualTo(this.clock.millis() + 120_000);
	}

	@Test
	void staleScheduleEntryIsRemovedWithoutPublishing() {
		this.scheduleStore.schedule(999_999L, T0.toEpochMilli());
		CheckScheduler.TickResult result = this.scheduler.runOnce();
		assertThat(result.published()).isZero();
		assertThat(result.removed()).isEqualTo(1);
		assertThat(this.scheduleStore.scoreOf(999_999L)).isNull();
	}

	@Test
	void reconcileRestoresEnabledMonitorsOnly() {
		long enabled = create("활성", 30, null);
		long paused = create("정지", 30, null);
		this.monitorService.pause(paused);

		this.redis.delete(MonitorScheduleStore.KEY); // Redis 스케줄이 통째로 사라진 상황
		this.scheduleStore.schedule(999_999L, T0.toEpochMilli()); // DB에 없는 찌꺼기

		ScheduleReconciler.ReconcileResult result = this.reconciler.reconcile();

		assertThat(result.added()).isEqualTo(1);
		assertThat(result.removed()).isEqualTo(1);
		assertThat(this.scheduleStore.allMonitorIds()).containsExactly(enabled);
		assertThat(this.monitorRepository.findEnabledIds()).containsExactly(enabled);
	}

	@Test
	void reconcileKeepsExistingSchedule() {
		long id = create("블로그", 30, null);
		this.scheduler.runOnce();
		long before = this.scheduleStore.scoreOf(id);
		this.clock.advance(Duration.ofSeconds(10));
		this.reconciler.reconcile();
		assertThat(this.scheduleStore.scoreOf(id)).isEqualTo(before);
	}

	@Test
	void skipsWhenAnotherInstanceHoldsTheLock() {
		create("블로그", 30, null);
		String token = this.lock.tryAcquire(CheckScheduler.LOCK_KEY, Duration.ofSeconds(30)).orElseThrow();
		try {
			CheckScheduler.TickResult result = this.scheduler.runOnce();
			assertThat(result.lockAcquired()).isFalse();
			assertThat(result.published()).isZero();
		}
		finally {
			this.lock.release(CheckScheduler.LOCK_KEY, token);
		}
		assertThat(this.scheduler.runOnce().published()).isEqualTo(1);
	}

	@Test
	void lockIsReleasedOnlyByOwner() {
		String token = this.lock.tryAcquire("bocho:lock:test", Duration.ofSeconds(30)).orElseThrow();
		assertThat(this.lock.tryAcquire("bocho:lock:test", Duration.ofSeconds(30))).isEmpty();
		assertThat(this.lock.release("bocho:lock:test", "someone-else")).isFalse();
		assertThat(this.lock.tryAcquire("bocho:lock:test", Duration.ofSeconds(30))).isEmpty();
		assertThat(this.lock.release("bocho:lock:test", token)).isTrue();
		assertThat(this.redis.getExpire("bocho:lock:test")).isEqualTo(-2L); // 키 없음
	}

	@Test
	void lockHasExpiry() {
		this.lock.tryAcquire("bocho:lock:ttl", Duration.ofSeconds(30)).orElseThrow();
		assertThat(this.redis.getExpire("bocho:lock:ttl")).isBetween(1L, 30L);
		this.redis.delete("bocho:lock:ttl");
	}

	@Test
	void concurrentSchedulersDoNotPublishDuplicates() throws Exception {
		int monitorCount = 30;
		for (int i = 0; i < monitorCount; i++) {
			create("m" + i, 30, null);
		}
		int threads = 8;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<CheckScheduler.TickResult>> futures = new ArrayList<>();
		for (int i = 0; i < threads; i++) {
			futures.add(pool.submit(() -> {
				start.await();
				return this.scheduler.runOnce();
			}));
		}
		start.countDown();
		int published = 0;
		for (Future<CheckScheduler.TickResult> future : futures) {
			published += future.get().published();
		}
		pool.shutdown();

		assertThat(published).isEqualTo(monitorCount);
		List<ConsumerRecord<String, String>> records = this.consumer.poll(monitorCount, Duration.ofSeconds(15),
				Duration.ofSeconds(2));
		assertThat(records).hasSize(monitorCount);
		Map<String, Long> perKey = records.stream()
			.collect(Collectors.groupingBy(ConsumerRecord::key, Collectors.counting()));
		assertThat(perKey).hasSize(monitorCount).allSatisfy((key, count) -> assertThat(count).isEqualTo(1L));
	}

	@Test
	void kafkaFailureKeepsScoreAndRetriesNextTick() {
		long id = create("블로그", 30, null);

		DefaultKafkaProducerFactory<String, String> brokenFactory = new DefaultKafkaProducerFactory<>(Map.of(
				ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:1", ProducerConfig.MAX_BLOCK_MS_CONFIG, 1000,
				ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
				ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
		try {
			CheckScheduler brokenScheduler = new CheckScheduler(this.scheduleStore, this.lock, this.monitorRepository,
					new CheckRequestPublisher(new KafkaTemplate<>(brokenFactory), this.jsonMapper), this.clock,
					this.properties);

			CheckScheduler.TickResult result = brokenScheduler.runOnce();

			assertThat(result.published()).isZero();
			assertThat(result.failed()).isEqualTo(1);
			assertThat(this.scheduleStore.scoreOf(id)).isEqualTo(T0.toEpochMilli()); // score 유지
			assertThat(this.redis.hasKey(CheckScheduler.LOCK_KEY)).isFalse(); // 실패해도 락은 풀림
		}
		finally {
			brokenFactory.destroy();
		}

		// Kafka가 정상이면 다음 차례에 발행됨
		assertThat(this.scheduler.runOnce().published()).isEqualTo(1);
	}

	private long create(String name, int intervalSeconds, String webhook) {
		return this.monitorService.create(request(name, intervalSeconds, webhook)).id();
	}

	private static MonitorRequest request(String name, int intervalSeconds, String webhook) {
		return new MonitorRequest(name, MonitorType.HTTP, "https://example.com/health", intervalSeconds, null, null,
				null, webhook);
	}

}
