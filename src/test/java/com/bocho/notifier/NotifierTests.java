package com.bocho.notifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.kafka.KafkaContainer;

import com.bocho.TestcontainersConfiguration;
import com.bocho.check.message.FailureReason;
import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.config.KafkaTopics;
import com.bocho.monitor.MonitorService;
import com.bocho.monitor.MonitorStatus;
import com.bocho.monitor.MonitorType;
import com.bocho.monitor.dto.MonitorRequest;
import com.bocho.common.time.DbClock;
import com.bocho.schedule.MutableClock;
import com.bocho.worker.TopicReader;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 알림 테스트. 디스코드 대신 {@link FakeDiscordServer}로 보낸다(설정 discord-base-url).
 * 통보는 Kafka monitor.status-changed에 직접 넣는다. 앱 시계는 12:30에 멈춰 있고, 재시도는 테스트가 시계를
 * "다음 시도 시각"으로 옮겨서 일으킨다(실제로 기다리지 않음). 간격은 운영 값(1초부터 2배, 최대 30초), 재시도 기한만 3분.
 */
@SpringBootTest(properties = { "bocho.scheduler.enabled=false", "bocho.notifier.enabled=true",
		"bocho.notifier.retry-window=3m", "bocho.notifier.request-timeout=2s", "bocho.notifier.dispatch-interval-ms=100" })
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class NotifierTests {

	static final String TOKEN = "SecretTok3n_abc-XYZ9";

	static final String WEBHOOK = "https://discord.com/api/webhooks/123456789012345678/" + TOKEN;

	static final FakeDiscordServer DISCORD;

	static final Instant START = Instant.parse("2026-12-09T03:30:00Z");

	static final OffsetDateTime NOON = OffsetDateTime.parse("2026-12-09T12:00:00+09:00");

	/** 앱 시계를 12:30(한국)에 멈춘다 → 통보 시각(12:00대)이 1시간 기준 안쪽, 표시 시각도 고정 */
	@TestConfiguration(proxyBeanMethods = false)
	static class ClockTestConfiguration {

		@Bean
		@Primary
		MutableClock testClock() {
			return new MutableClock(Instant.parse("2026-12-09T03:30:00Z"), ZoneId.of("Asia/Seoul"));
		}

		/** 알림 맡기·다음 시도는 DB 시계를 쓴다. 테스트에서는 DB 시계도 멈춘 시계를 따르게 해서 시간을 앞으로 돌린다 */
		@Bean
		@Primary
		DbClock testDbClock(JdbcTemplate jdbc, MutableClock clock) {
			return new DbClock(jdbc, clock) {
				@Override
				public Instant instant() {
					return clock.instant();
				}
			};
		}

	}

	static {
		try {
			DISCORD = new FakeDiscordServer();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	@DynamicPropertySource
	static void discord(DynamicPropertyRegistry registry) {
		registry.add("bocho.notifier.discord-base-url", DISCORD::baseUrl);
	}

	@AfterAll
	static void stopDiscord() {
		DISCORD.close();
	}

	@Autowired
	MonitorService monitorService;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	KafkaTemplate<String, String> kafkaTemplate;

	@Autowired
	KafkaContainer kafka;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	WebApplicationContext context;

	@Autowired
	MutableClock clock;

	@Autowired
	DbClock dbClock;

	@Autowired
	NotificationStore store;

	@Autowired
	DiscordMessages messages;

	@Autowired
	DiscordSender sender;

	@Autowired
	DeadLetterPublisher deadLetters;

	@Autowired
	NotifierProperties properties;

	TopicReader dlq;

	@BeforeEach
	void setUp() {
		DISCORD.reset();
		this.clock.set(START);
		this.jdbc.update("DELETE FROM notification WHERE status = 'PENDING'");
		this.dlq = new TopicReader(this.kafka.getBootstrapServers(), KafkaTopics.MONITOR_STATUS_CHANGED_DLQ);
	}

	@AfterEach
	void tearDown() {
		this.dlq.close();
	}

	// ---------- 보내기·내용 ----------

	@Test
	void downThenRecoverySendsRedThenGreenEmbed() throws Exception {
		long id = createMonitor("배차 ERP", WEBHOOK);
		MonitorStatusChangedMessage down = down(id, "배차 ERP", FailureReason.TIMEOUT, "응답 없음 (5초)");
		send(down);
		send(recovery(id, "배차 ERP", 243L));

		List<FakeDiscordServer.Received> got = DISCORD.await(2, Duration.ofSeconds(20));
		assertThat(got).hasSize(2);
		assertThat(got.get(0).method()).isEqualTo("POST");
		assertThat(got.get(0).uri()).isEqualTo("/api/webhooks/123456789012345678/" + TOKEN); // 경로 그대로
		String downBody = got.get(0).body();
		assertThat((String) JsonPath.read(downBody, "$.username")).isEqualTo("Bocho");
		assertThat((String) JsonPath.read(downBody, "$.embeds[0].title")).isEqualTo("🔴 [장애] 배차 ERP");
		assertThat((Integer) JsonPath.read(downBody, "$.embeds[0].color")).isEqualTo(DiscordMessages.RED);
		assertThat(fields(downBody)).containsEntry("대상", "127.0.0.1:1")
			.containsEntry("방식", "TCP")
			.containsEntry("이유", "응답 시간 초과")
			.containsEntry("발생 시각", "2026-12-09 12:00:00 (한국 시간)")
			.doesNotContainKey("오류 설명");
		// 오류 원문은 크게 보이는 칸이 아니라 맨 아래 작은 글씨(footer)에만
		assertThat((String) JsonPath.read(downBody, "$.embeds[0].footer.text"))
			.isEqualTo("Bocho 서버 감시 · 원문: 응답 없음 (5초)");

		String upBody = got.get(1).body();
		assertThat((String) JsonPath.read(upBody, "$.embeds[0].title")).isEqualTo("🟢 [복구] 배차 ERP");
		assertThat((Integer) JsonPath.read(upBody, "$.embeds[0].color")).isEqualTo(DiscordMessages.GREEN);
		assertThat(fields(upBody)).containsEntry("장애 시간", "4분 3초")
			.containsEntry("복구 시각", "2026-12-09 12:04:03 (한국 시간)");

		awaitStatus(down.eventId(), "SENT");
		assertThat(row(down.eventId())).containsEntry("status", "SENT")
			.containsEntry("kind", "DOWN")
			.containsEntry("attempts", 1);
	}

	@Test
	void mentionsAreBlocked() throws Exception {
		long id = createMonitor("@everyone 서버", WEBHOOK);
		send(down(id, "@everyone 서버", FailureReason.CONNECTION_REFUSED, "거부"));
		String body = DISCORD.await(1, Duration.ofSeconds(20)).get(0).body();
		assertThat((String) JsonPath.read(body, "$.embeds[0].title")).contains("@everyone");
		assertThat((List<?>) JsonPath.read(body, "$.allowed_mentions.parse")).isEmpty(); // 아무도 호출 안 됨
		assertThat(body).doesNotContain("\"content\"");
	}

	@Test
	void webhookIsReadFromDbAtSendTime() throws Exception {
		long id = createMonitor("주소 바꿈", WEBHOOK);
		this.jdbc.update("UPDATE monitor SET discord_webhook_url = ? WHERE id = ?",
				"https://discord.com/api/webhooks/999/NewToken?thread_id=42", id);
		send(down(id, "주소 바꿈", FailureReason.TIMEOUT, null));
		assertThat(DISCORD.await(1, Duration.ofSeconds(20)).get(0).uri())
			.isEqualTo("/api/webhooks/999/NewToken?thread_id=42");
	}

	@Test
	void sameEventIdTwiceSendsOnce() throws Exception {
		long id = createMonitor("중복", WEBHOOK);
		MonitorStatusChangedMessage down = down(id, "중복", FailureReason.TIMEOUT, null);
		send(down);
		send(down);
		MonitorStatusChangedMessage marker = recovery(id, "중복", 10L); // 같은 칸이라 앞의 둘이 끝난 뒤 처리됨
		send(marker);
		assertThat(DISCORD.await(2, Duration.ofSeconds(20))).hasSize(2);
		awaitStatus(marker.eventId(), "SENT");
		assertThat(DISCORD.received()).hasSize(2); // DOWN 1 + 복구 1
		assertThat(count("SELECT COUNT(*) FROM notification WHERE event_id = ?", down.eventId())).isEqualTo(1);
	}

	// ---------- 재시도·포기·DLQ ----------

	@Test
	void retriesServerErrorWithGrowingGapThenSucceeds() throws Exception {
		long id = createMonitor("500 두 번", WEBHOOK);
		DISCORD.reply(500);
		DISCORD.reply(502);
		MonitorStatusChangedMessage down = down(id, "500 두 번", FailureReason.TIMEOUT, null);
		send(down);
		List<Duration> waits = drive(down.eventId(), null);
		assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2)); // 1초, 2초(2배)
		assertThat(DISCORD.received()).hasSize(3);
		assertThat(row(down.eventId())).containsEntry("status", "SENT").containsEntry("attempts", 3);
		assertThat(row(down.eventId()).get("next_attempt_at")).isNull();
	}

	@Test
	void waitsRetryAfterOn429() throws Exception {
		long id = createMonitor("429", WEBHOOK);
		DISCORD.reply(429, "{\"message\":\"You are being rate limited.\",\"retry_after\":0.8,\"global\":false}",
				Map.of());
		MonitorStatusChangedMessage down = down(id, "429", FailureReason.TIMEOUT, null);
		send(down);
		assertThat(drive(down.eventId(), null)).containsExactly(Duration.ofMillis(800)); // 디스코드가 말한 0.8초
		assertThat(row(down.eventId())).containsEntry("status", "SENT").containsEntry("attempts", 2);
	}

	@Test
	void clientErrorFailsImmediatelyToDlqWithoutToken(CapturedOutput output) throws Exception {
		long id = createMonitor("404", WEBHOOK);
		DISCORD.reply(404, "{\"message\": \"Unknown Webhook\", \"code\": 10015}", Map.of());
		MonitorStatusChangedMessage down = down(id, "404", FailureReason.TIMEOUT, null);
		send(down);

		ConsumerRecord<String, String> dead = this.dlq
			.await(r -> r.value().contains(down.eventId()), Duration.ofSeconds(20))
			.orElseThrow(() -> new AssertionError("DLQ에 없음"));
		assertThat(DISCORD.received()).hasSize(1); // 다시 보내지 않음
		assertThat(dead.key()).isEqualTo(Long.toString(id));
		assertThat((String) JsonPath.read(dead.value(), "$.event.eventId")).isEqualTo(down.eventId());
		assertThat((Integer) JsonPath.read(dead.value(), "$.attempts")).isEqualTo(1);
		assertThat((Integer) JsonPath.read(dead.value(), "$.httpStatus")).isEqualTo(404);
		assertThat((String) JsonPath.read(dead.value(), "$.error")).contains("HTTP 404").contains("Unknown Webhook");
		awaitStatus(down.eventId(), "FAILED");
		assertThat(row(down.eventId())).containsEntry("status", "FAILED").containsEntry("attempts", 1);

		// 로그·DLQ·기록 어디에도 Webhook 토큰이 없다
		assertThat(dead.value()).doesNotContain(TOKEN);
		assertThat(output.getAll()).contains("알림 FAILED monitor " + id).doesNotContain(TOKEN);
		assertThat((String) row(down.eventId()).get("last_error")).doesNotContain(TOKEN);
	}

	@Test
	void keepsRetryingForRetryWindowThenFailsToDlq() throws Exception {
		long id = createMonitor("계속 503", hook(7001));
		DISCORD.always("/7001/", 503, "");
		MonitorStatusChangedMessage down = down(id, "계속 503", FailureReason.TIMEOUT, null);
		send(down);
		List<Duration> waits = drive(down.eventId(), null);

		// 1, 2, 4, 8, 16초 → 최대 30초 간격으로, 들어온 때(12:30:00)부터 3분(12:33:00)까지
		assertThat(waits.subList(0, 8)).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2),
				Duration.ofSeconds(4), Duration.ofSeconds(8), Duration.ofSeconds(16), Duration.ofSeconds(30),
				Duration.ofSeconds(30), Duration.ofSeconds(30));
		assertThat(this.clock.instant()).isEqualTo(START.plus(Duration.ofMinutes(3))); // 마지막 시도는 기한에 맞춤
		assertThat(DISCORD.receivedFor("/7001/")).hasSize(11);
		assertThat(row(down.eventId())).containsEntry("status", "FAILED").containsEntry("attempts", 11);
		assertThat((String) row(down.eventId()).get("last_error")).startsWith("HTTP 503");
		assertThat(this.dlq.await(r -> r.value().contains(down.eventId()), Duration.ofSeconds(20))).isPresent();
	}

	@Test
	void connectionFailureAndTimeoutAreRetried() throws Exception {
		// 디스코드에 연결조차 안 되는 경우: 존재하지 않는 포트로 보내는 sender를 따로 만든다
		NotifierProperties broken = new NotifierProperties(true, "g", 1, "http://127.0.0.1:1", Duration.ofSeconds(1),
				Duration.ofHours(1), Duration.ofSeconds(1), Duration.ofSeconds(30), Duration.ofSeconds(60),
				Duration.ofHours(1), "Bocho", 1000, Duration.ofSeconds(30), 20);
		DiscordSender brokenSender = new DiscordSender(new DiscordClient(broken, this.jsonMapper), broken);
		DiscordSender.Attempt attempt = brokenSender.attempt(WEBHOOK, "{}");
		assertThat(attempt.result()).isEqualTo(DiscordSender.Result.RETRY); // 포기하지 않음
		assertThat(attempt.httpStatus()).isNull();
		assertThat(attempt.error()).startsWith("연결 실패").doesNotContain(TOKEN);
		assertThat(List.of(1, 2, 3, 4, 5, 6, 7).stream().map(this.sender::backoff).map(Duration::toSeconds))
			.containsExactly(1L, 2L, 4L, 8L, 16L, 30L, 30L);
	}

	// ---------- 순서·막힘 없음 ----------

	@Test
	void downIsDeliveredAfterTwoMinuteOutageAndRecoveryFollows() throws Exception {
		long id = createMonitor("순서", hook(7002));
		DISCORD.always("/7002/", 503, ""); // 디스코드(또는 회사 인터넷) 끊김
		MonitorStatusChangedMessage down = down(id, "순서", FailureReason.TIMEOUT, null);
		send(down);
		awaitAttempts(down.eventId(), 1);
		MonitorStatusChangedMessage up = recovery(id, "순서", 60L);
		send(up); // 장애 알림이 재시도 중일 때 복구 통보 도착
		awaitStatus(up.eventId(), "PENDING");

		drive(down.eventId(), Duration.ofMinutes(2)); // 2분 뒤 다시 연결됨
		awaitStatus(up.eventId(), "SENT");

		List<FakeDiscordServer.Received> got = DISCORD.receivedFor("/7002/");
		assertThat(got.get(got.size() - 1).body()).contains("[복구]");
		assertThat(got.subList(0, got.size() - 1)).allMatch(r -> r.body().contains("[장애]")); // 복구는 장애가 나간 뒤
		assertThat(got).filteredOn(r -> r.body().contains("[복구]")).hasSize(1);
		assertThat(row(down.eventId())).containsEntry("status", "SENT");
	}

	@Test
	void retryingMonitorDoesNotDelayOtherMonitor() throws Exception {
		long a = createMonitor("A 429", hook(7003));
		long b = createMonitor("B 정상", hook(7004));
		DISCORD.always("/7003/", 429, "{\"message\":\"You are being rate limited.\",\"retry_after\":60.0}");
		MonitorStatusChangedMessage downA = down(a, "A 429", FailureReason.TIMEOUT, null);
		send(downA);
		awaitAttempts(downA.eventId(), 1); // A는 60초 뒤 재시도 대기 (시계는 멈춰 있음)

		MonitorStatusChangedMessage downB = down(b, "B 정상", FailureReason.TIMEOUT, null);
		sendRaw(Long.toString(a), this.jsonMapper.writeValueAsString(downB)); // 일부러 A와 같은 칸에
		long started = System.nanoTime();
		awaitStatus(downB.eventId(), "SENT");
		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
		assertThat(DISCORD.receivedFor("/7004/")).hasSize(1);
		assertThat(row(downA.eventId())).containsEntry("status", "PENDING").containsEntry("attempts", 1);
		java.time.LocalDateTime nextA = this.jdbc.queryForObject(
				"SELECT next_attempt_at FROM notification WHERE event_id = ?",
				(rs, n) -> rs.getObject(1, java.time.LocalDateTime.class), downA.eventId());
		assertThat(nextA).isEqualTo(java.time.LocalDateTime.parse("2026-12-09T12:31:00")); // 60초 뒤
	}

	@Test
	void pendingClaimedByCrashedAppIsResumedAfterClaimTimeout() throws Exception {
		long id = createMonitor("재시작", hook(7005));
		MonitorStatusChangedMessage down = down(id, "재시작", FailureReason.TIMEOUT, null);
		// 보내던 앱이 죽었다: 맡은 표시만 남고(30초) 결과는 기록되지 않음
		java.time.LocalDateTime now = java.time.LocalDateTime.now(this.clock);
		enqueueClaimed(down, id, now, now.plusSeconds(30));
		Thread.sleep(1000);
		assertThat(DISCORD.receivedFor("/7005/")).isEmpty(); // 아직 다른 앱이 맡은 중

		this.clock.advance(Duration.ofSeconds(31));
		awaitStatus(down.eventId(), "SENT");
		assertThat(DISCORD.receivedFor("/7005/")).hasSize(1);
	}

	@Test
	void twoAppsDoNotSendSameNotificationTwice() throws Exception {
		// 앱 2대 = 발송기 여러 개가 같은 DB를 본다 (스케줄 발송기 + 직접 만든 2개)
		NotificationDispatcher second = new NotificationDispatcher(this.store, this.messages, this.sender,
				this.deadLetters, this.properties, this.jsonMapper, this.dbClock);
		NotificationDispatcher third = new NotificationDispatcher(this.store, this.messages, this.sender,
				this.deadLetters, this.properties, this.jsonMapper, this.dbClock);
		List<String> eventIds = new java.util.ArrayList<>();
		for (int i = 0; i < 15; i++) {
			long id = createMonitor("2대 " + i, hook(7100 + i));
			MonitorStatusChangedMessage down = down(id, "2대 " + i, FailureReason.TIMEOUT, null);
			MonitorStatusChangedMessage up = recovery(id, "2대 " + i, 30L);
			this.store.enqueue(down.eventId(), id, 7L, NotificationStore.Kind.DOWN,
					this.jsonMapper.writeValueAsString(down));
			this.store.enqueue(up.eventId(), id, 7L, NotificationStore.Kind.RECOVERY,
					this.jsonMapper.writeValueAsString(up));
			eventIds.add(up.eventId());
		}
		try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
			for (NotificationDispatcher d : List.of(second, third)) {
				pool.execute(() -> {
					for (int n = 0; n < 200 && this.store.countPending() > 0; n++) {
						d.dispatch();
						Thread.onSpinWait();
					}
				});
			}
		}
		for (String eventId : eventIds) {
			awaitStatus(eventId, "SENT");
		}
		for (int i = 0; i < 15; i++) {
			List<FakeDiscordServer.Received> got = DISCORD.receivedFor("/" + (7100 + i) + "/");
			assertThat(got).hasSize(2); // 장애 1 + 복구 1, 중복 없음
			assertThat(got.get(0).body()).contains("[장애]");
			assertThat(got.get(1).body()).contains("[복구]");
		}
		second.destroy();
		third.destroy();
	}

	// ---------- 보내지 않는 경우 ----------

	@Test
	void claimUsesDbClockSoAppWithFastClockDoesNotTakeOverClaim() throws Exception {
		// 진짜 DB 시계 (테스트 전체는 멈춘 시계를 쓰지만 여기서는 실제 DB의 NOW(6))
		DbClock realDb = new DbClock(this.jdbc, this.clock);
		assertThat(Duration.between(realDb.instant(), Instant.now()).abs()).isLessThan(Duration.ofSeconds(5));

		long id = createMonitor("시계 어긋남", hook(7006));
		MonitorStatusChangedMessage down = down(id, "시계 어긋남", FailureReason.TIMEOUT, null);
		// 앱 A가 DB 시계 기준 30초 동안 맡음
		java.time.LocalDateTime dbNow = realDb.now();
		long rowId = enqueueClaimed(down, id, dbNow, dbNow.plusSeconds(30));

		// 앱 B: 앱 시계가 25초 앞서 있다. 예전처럼 앱 시계로 비교했다면 "맡은 기한 지남"으로 보고 다시 맡았을 것
		java.time.Clock fastClock = java.time.Clock.offset(java.time.Clock.system(this.clock.getZone()),
				Duration.ofSeconds(25));
		java.time.LocalDateTime fastNow = java.time.LocalDateTime.now(fastClock);
		assertThat(fastNow).isAfter(dbNow.plusSeconds(20));
		NotificationDispatcher appB = new NotificationDispatcher(this.store, this.messages, this.sender, this.deadLetters,
				this.properties, this.jsonMapper, new DbClock(this.jdbc, fastClock));
		assertThat(appB.dispatch()).isZero(); // DB 시계로는 아직 A가 맡은 중
		Thread.sleep(500);
		assertThat(DISCORD.receivedFor("/7006/")).isEmpty();
		assertThat(row(down.eventId())).containsEntry("status", "PENDING");
		this.jdbc.update("DELETE FROM notification WHERE id = ?", rowId);
	}

	// ---------- 늦게 넣은 Webhook ----------

	@Test
	void addingWebhookToDownMonitorSendsOngoingDownOnceAndSameAddressSendsNothing() throws Exception {
		long id = createMonitor("늦은 주소", null);
		long incidentId = makeDown(id, "TIMEOUT");

		// 같은 요청에서 주소를 넣으면 "장애 진행 중" 알림 1건
		this.monitorService.update(id, request("늦은 주소", hook(7201)));
		List<FakeDiscordServer.Received> got = DISCORD.await(1, Duration.ofSeconds(20));
		assertThat(got).hasSize(1);
		assertThat(got.get(0).uri()).isEqualTo("/api/webhooks/7201/" + TOKEN);
		String body = got.get(0).body();
		assertThat((String) JsonPath.read(body, "$.embeds[0].title")).isEqualTo("🔴 [장애 진행 중] 늦은 주소");
		assertThat(fields(body)).containsEntry("장애 시작 시각", "2026-12-09 12:10:00 (한국 시간)")
			.containsEntry("이유", "응답 시간 초과")
			.containsKey("안내");
		assertThat((String) fields(body).get("안내")).contains("이미 장애가 진행 중");
		Map<String, Object> sent = this.jdbc.queryForMap(
				"SELECT kind, incident_id, status FROM notification WHERE monitor_id = ? AND kind = 'DOWN'", id);
		assertThat(sent).containsEntry("kind", "DOWN").containsEntry("incident_id", incidentId);
		awaitCount(id, "SENT", 1);

		// 같은 주소로 다시 저장, 칸을 보내지 않음(유지) → 0건
		this.monitorService.update(id, request("늦은 주소", hook(7201)));
		this.monitorService.update(id, request("늦은 주소 이름만", null));
		Thread.sleep(1500);
		assertThat(DISCORD.receivedFor("/7201/")).hasSize(1);
		assertThat(count("SELECT COUNT(*) FROM notification WHERE monitor_id = ?", id)).isEqualTo(1);

		// 다른 주소로 바꾸면 그 주소로 1건 더
		this.monitorService.update(id, request("늦은 주소", hook(7202)));
		assertThat(DISCORD.await(2, Duration.ofSeconds(20))).hasSize(2);
		assertThat(DISCORD.receivedFor("/7202/")).hasSize(1);
	}

	@Test
	void addingWebhookToPausedOrHealthyMonitorSendsNothing() throws Exception {
		long paused = createMonitor("정지 중 장애", null);
		makeDown(paused, "TIMEOUT");
		this.monitorService.pause(paused);
		this.monitorService.update(paused, request("정지 중 장애", hook(7203)));

		long healthy = createMonitor("정상", null);
		this.jdbc.update("UPDATE monitor SET status = 'UP' WHERE id = ?", healthy);
		this.monitorService.update(healthy, request("정상", hook(7204)));

		Thread.sleep(1500);
		assertThat(DISCORD.received()).isEmpty();
		assertThat(count("SELECT COUNT(*) FROM notification WHERE monitor_id IN (" + paused + ", " + healthy + ")",
				null)).isZero();
	}

	@Test
	void ongoingDownIsNotQueuedTwiceWhilePending() throws Exception {
		DISCORD.always("/7205/", 503, "{}"); // 첫 알림이 재시도 대기(PENDING)로 남게
		DISCORD.always("/7206/", 503, "{}");
		long id = createMonitor("재시도 중 주소 변경", null);
		makeDown(id, "TIMEOUT");
		this.monitorService.update(id, request("재시도 중 주소 변경", hook(7205)));
		this.monitorService.update(id, request("재시도 중 주소 변경", hook(7206)));
		// 아직 못 보낸 장애 알림이 있으면 새로 넣지 않는다 (보낼 때 최신 주소로 간다)
		assertThat(count("SELECT COUNT(*) FROM notification WHERE monitor_id = ? AND kind = 'DOWN'", id)).isEqualTo(1);
		DISCORD.clearAlways();
	}

	@Test
	void skipsWithoutBreakingLaterNotifications() throws Exception {
		long id = createMonitor("정상", WEBHOOK);
		long noWebhook = createMonitor("Webhook 없음", null);
		String key = Long.toString(id); // 모두 같은 칸에 넣어 차례를 보장

		sendRaw(key, "{ 깨진 JSON");
		sendRaw(key, "{\"eventId\":\"t-1\",\"monitorId\":" + id + ",\"note\":\"시험\"}"); // 5단계 시험 이벤트와 같은 모양
		sendRaw(key, "{}");
		MonitorStatusChangedMessage deleted = down(999_999L, "삭제됨", FailureReason.TIMEOUT, null);
		sendRaw(key, this.jsonMapper.writeValueAsString(deleted));
		MonitorStatusChangedMessage none = down(noWebhook, "Webhook 없음", FailureReason.TIMEOUT, null);
		sendRaw(key, this.jsonMapper.writeValueAsString(none));
		MonitorStatusChangedMessage old = new MonitorStatusChangedMessage(UUID.randomUUID().toString(), id, "정상",
				MonitorStatus.UP, MonitorStatus.DOWN, FailureReason.TIMEOUT, null, 1L,
				NOON.minusHours(2), null); // 앱 시계(12:30)보다 2시간 30분 전
		sendRaw(key, this.jsonMapper.writeValueAsString(old));
		MonitorStatusChangedMessage fresh = down(id, "정상", FailureReason.TIMEOUT, null);
		send(fresh);

		assertThat(DISCORD.await(1, Duration.ofSeconds(20))).hasSize(1);
		awaitStatus(fresh.eventId(), "SENT");
		assertThat(DISCORD.received()).hasSize(1); // 마지막 정상 통보만 보냄
		assertThat(DISCORD.received().get(0).body()).contains("🔴 [장애] 정상");
		assertThat(row(none.eventId())).containsEntry("status", "SKIPPED").containsEntry("last_error", "Webhook 없음");
		assertThat(row(old.eventId())).containsEntry("status", "SKIPPED");
		assertThat((String) row(old.eventId()).get("last_error")).startsWith("오래된 통보");
		assertThat(count("SELECT COUNT(*) FROM notification WHERE event_id = ?", deleted.eventId())).isZero();
	}

	@Test
	void deletingMonitorDeletesItsNotifications() throws Exception {
		long id = createMonitor("지울 모니터", WEBHOOK);
		MonitorStatusChangedMessage down = down(id, "지울 모니터", FailureReason.TIMEOUT, null);
		send(down);
		awaitRow(down.eventId());
		this.monitorService.delete(id);
		assertThat(count("SELECT COUNT(*) FROM notification WHERE monitor_id = ?", id)).isZero();
	}

	// ---------- 테스트 알림 API ----------

	@Test
	void testNotificationApi() throws Exception {
		MockMvc mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
		long id = createMonitor("테스트 알림", WEBHOOK);
		mvc.perform(post("/api/monitors/{id}/test-notification", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SENT"))
			.andExpect(jsonPath("$.discordStatus").value(204));
		String body = DISCORD.await(1, Duration.ofSeconds(5)).get(0).body();
		assertThat((String) JsonPath.read(body, "$.embeds[0].title")).isEqualTo("🔔 [테스트] 테스트 알림 — Bocho 알림 연결 확인");
		assertThat(count("SELECT COUNT(*) FROM notification WHERE monitor_id = ? AND kind = 'TEST' AND status = 'SENT'",
				id)).isEqualTo(1);

		// 디스코드가 거절 → 502, 재시도 없음, 토큰 노출 없음
		DISCORD.reset();
		DISCORD.reply(401, "{\"message\": \"Invalid Webhook Token\", \"code\": 50027}", Map.of());
		String error = mvc.perform(post("/api/monitors/{id}/test-notification", id))
			.andExpect(status().isBadGateway())
			.andExpect(jsonPath("$.code").value("DISCORD_FAILED"))
			.andReturn()
			.getResponse()
			.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		assertThat(error).contains("디스코드 응답 코드 401").doesNotContain(TOKEN);
		assertThat(DISCORD.received()).hasSize(1);

		long noWebhook = createMonitor("Webhook 없음", null);
		mvc.perform(post("/api/monitors/{id}/test-notification", noWebhook))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("NO_WEBHOOK"));
		mvc.perform(post("/api/monitors/{id}/test-notification", 999_999))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("MONITOR_NOT_FOUND"));
	}

	// ---------- 도우미 ----------

	MonitorRequest request(String name, String webhook) {
		return new MonitorRequest(name, MonitorType.TCP, "127.0.0.1:1", 60, 5, null, null, webhook);
	}

	/** 결과처리기 없이 DB만 장애 상태로 만든다 (12:10 시작, 이 시점 알림 없음 = Webhook 없이 DOWN이 된 상황) */
	long makeDown(long monitorId, String reason) {
		this.jdbc.update("UPDATE monitor SET status = 'DOWN', status_changed_at = '2026-12-09 12:10:00' WHERE id = ?",
				monitorId);
		this.jdbc.update("""
				INSERT INTO incident (monitor_id, started_at, failure_reason, error_message)
				VALUES (?, '2026-12-09 12:10:00', ?, 'java.net.SocketTimeoutException: Connect timed out')""", monitorId,
				reason);
		return this.jdbc.queryForObject("SELECT id FROM incident WHERE monitor_id = ? AND ended_at IS NULL", Long.class,
				monitorId);
	}

	void awaitCount(long monitorId, String status, int expected) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (count("SELECT COUNT(*) FROM notification WHERE monitor_id = ? AND status = '" + status + "'",
				monitorId) < expected) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError(status + " " + expected + "건이 안 됨: monitor " + monitorId);
			}
			Thread.sleep(20);
		}
	}

	long createMonitor(String name, String webhook) {
		return this.monitorService
			.create(new MonitorRequest(name, MonitorType.TCP, "127.0.0.1:1", 60, 5, null, null, webhook))
			.id();
	}

	/** 장애 통보 (12:00 발생) */
	MonitorStatusChangedMessage down(long id, String name, FailureReason reason, String error) {
		return new MonitorStatusChangedMessage(UUID.randomUUID().toString(), id, name, MonitorStatus.UP,
				MonitorStatus.DOWN, reason, error, 7L, changedAt(0), null);
	}

	MonitorStatusChangedMessage recovery(long id, String name, long downtime) {
		return new MonitorStatusChangedMessage(UUID.randomUUID().toString(), id, name, MonitorStatus.DOWN,
				MonitorStatus.UP, null, null, 7L, changedAt(downtime), downtime);
	}

	/** 12:00(+09:00) + seconds. 앱 시계는 12:30에 멈춰 있으므로 1시간 기준 안쪽 */
	static OffsetDateTime changedAt(long seconds) {
		return NOON.plusSeconds(seconds);
	}

	void send(MonitorStatusChangedMessage event) throws Exception {
		sendRaw(Long.toString(event.monitorId()), this.jsonMapper.writeValueAsString(event));
	}

	void sendRaw(String key, String value) throws Exception {
		this.kafkaTemplate.send(KafkaTopics.MONITOR_STATUS_CHANGED, key, value).get(10, TimeUnit.SECONDS);
	}

	Map<String, Object> fields(String body) {
		List<Map<String, Object>> list = JsonPath.read(body, "$.embeds[0].fields");
		Map<String, Object> map = new java.util.LinkedHashMap<>();
		list.forEach(f -> map.put((String) f.get("name"), f.get("value")));
		return map;
	}

	static String hook(int webhookId) {
		return "https://discord.com/api/webhooks/" + webhookId + "/" + TOKEN;
	}

	/**
	 * 재시도를 끝까지 진행시킨다: 알림이 재시도 대기에 들어갈 때마다 앱 시계를 "다음 시도 시각"으로 옮긴다.
	 * outage가 있으면 시계가 그만큼 지난 뒤 가짜 디스코드의 고정 실패 응답을 치운다(다시 연결됨).
	 * @return 매번 기다린 간격
	 */
	List<Duration> drive(String eventId, Duration outage) throws InterruptedException {
		List<Duration> waits = new java.util.ArrayList<>();
		long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
		while (System.nanoTime() < deadline) {
			List<Map<String, Object>> rows = this.jdbc.queryForList(
					"SELECT status, claimed_until, next_attempt_at FROM notification WHERE event_id = ?", eventId);
			if (!rows.isEmpty() && !"PENDING".equals(rows.get(0).get("status"))) {
				return waits;
			}
			if (!rows.isEmpty() && rows.get(0).get("claimed_until") == null) {
				java.time.LocalDateTime next = this.jdbc.queryForObject(
						"SELECT next_attempt_at FROM notification WHERE event_id = ?",
						(rs, n) -> rs.getObject(1, java.time.LocalDateTime.class), eventId);
				java.time.LocalDateTime now = java.time.LocalDateTime.now(this.clock);
				if (next != null && next.isAfter(now)) {
					waits.add(Duration.between(now, next));
					this.clock.set(next.atZone(this.clock.getZone()).toInstant());
					if (outage != null && !this.clock.instant().isBefore(START.plus(outage))) {
						DISCORD.clearAlways();
					}
				}
			}
			Thread.sleep(20);
		}
		throw new AssertionError("재시도가 끝나지 않음: " + eventId);
	}

	void awaitAttempts(String eventId, int attempts) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (count("SELECT COUNT(*) FROM notification WHERE event_id = ? AND attempts >= " + attempts
				+ " AND claimed_until IS NULL", eventId) == 0) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("시도 " + attempts + "회가 안 됨: " + eventId);
			}
			Thread.sleep(20);
		}
	}

	void awaitStatus(String eventId, String status) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (count("SELECT COUNT(*) FROM notification WHERE event_id = ? AND status = '" + status + "'",
				eventId) == 0) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError(status + "가 안 됨: " + eventId + " " + rowOrNull(eventId));
			}
			Thread.sleep(20);
		}
	}

	Map<String, Object> rowOrNull(String eventId) {
		List<Map<String, Object>> rows = this.jdbc.queryForList("SELECT * FROM notification WHERE event_id = ?",
				eventId);
		return rows.isEmpty() ? null : rows.get(0);
	}

	void awaitRow(String eventId) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (count("SELECT COUNT(*) FROM notification WHERE event_id = ?", eventId) == 0
				&& System.nanoTime() < deadline) {
			Thread.sleep(50);
		}
	}

	/**
	 * "다른 앱이 맡은 중"인 알림을 만든다. 넣기(enqueue)와 맡기(claim)를 한 트랜잭션으로 묶는다:
	 * 커밋 전에는 0.1초마다 도는 진짜 발송기에 행이 보이지 않으므로, 발송기가 사이에 먼저 맡아 보내는 경합이 없다
	 * (따로 부르면 그 틈에 발송기가 보내 버려 claim이 false가 될 수 있음 — 9-2 CI에서 1번 실패).
	 * @return 알림 행 id
	 */
	long enqueueClaimed(MonitorStatusChangedMessage message, long monitorId, java.time.LocalDateTime dbNow,
			java.time.LocalDateTime until) throws Exception {
		String payload = this.jsonMapper.writeValueAsString(message);
		Long rowId = new TransactionTemplate(this.transactionManager).execute((tx) -> {
			assertThat(this.store.enqueue(message.eventId(), monitorId, 7L, NotificationStore.Kind.DOWN, payload))
				.isTrue();
			long id = (Long) row(message.eventId()).get("id");
			assertThat(this.store.claim(id, dbNow, until)).isTrue();
			return id;
		});
		return rowId;
	}

	Map<String, Object> row(String eventId) {
		return this.jdbc.queryForMap("SELECT * FROM notification WHERE event_id = ?", eventId);
	}

	long count(String sql, Object arg) {
		Long value = (arg != null) ? this.jdbc.queryForObject(sql, Long.class, arg)
				: this.jdbc.queryForObject(sql, Long.class);
		return (value != null) ? value : 0;
	}

}
