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
import com.bocho.schedule.MutableClock;
import com.bocho.worker.TopicReader;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 알림 테스트. 디스코드 대신 {@link FakeDiscordServer}로 보낸다(설정 discord-base-url).
 * 통보는 Kafka monitor.status-changed에 직접 넣는다. 재시도 간격은 짧게(0.1초부터).
 */
@SpringBootTest(properties = { "bocho.scheduler.enabled=false", "bocho.notifier.enabled=true",
		"bocho.notifier.max-attempts=4", "bocho.notifier.initial-backoff=100ms", "bocho.notifier.max-backoff=400ms",
		"bocho.notifier.max-retry-after=2s", "bocho.notifier.request-timeout=2s" })
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class NotifierTests {

	static final String TOKEN = "SecretTok3n_abc-XYZ9";

	static final String WEBHOOK = "https://discord.com/api/webhooks/123456789012345678/" + TOKEN;

	static final FakeDiscordServer DISCORD;

	static final OffsetDateTime NOON = OffsetDateTime.parse("2026-12-09T12:00:00+09:00");

	/** 앱 시계를 12:30(한국)에 멈춘다 → 통보 시각(12:00대)이 1시간 기준 안쪽, 표시 시각도 고정 */
	@TestConfiguration(proxyBeanMethods = false)
	static class ClockTestConfiguration {

		@Bean
		@Primary
		MutableClock testClock() {
			return new MutableClock(Instant.parse("2026-12-09T03:30:00Z"), ZoneId.of("Asia/Seoul"));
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
	KafkaTemplate<String, String> kafkaTemplate;

	@Autowired
	KafkaContainer kafka;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	WebApplicationContext context;

	TopicReader dlq;

	@BeforeEach
	void setUp() {
		DISCORD.reset();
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
			.containsEntry("오류 설명", "응답 없음 (5초)")
			.containsEntry("발생 시각", "2026-12-09 12:00:00 (한국 시간)");

		String upBody = got.get(1).body();
		assertThat((String) JsonPath.read(upBody, "$.embeds[0].title")).isEqualTo("🟢 [복구] 배차 ERP");
		assertThat((Integer) JsonPath.read(upBody, "$.embeds[0].color")).isEqualTo(DiscordMessages.GREEN);
		assertThat(fields(upBody)).containsEntry("장애 시간", "4분 3초")
			.containsEntry("복구 시각", "2026-12-09 12:04:03 (한국 시간)");

		awaitRow(down.eventId());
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
		awaitRow(marker.eventId());
		assertThat(DISCORD.received()).hasSize(2); // DOWN 1 + 복구 1
		assertThat(count("SELECT COUNT(*) FROM notification WHERE event_id = ?", down.eventId())).isEqualTo(1);
	}

	// ---------- 재시도·포기·DLQ ----------

	@Test
	void retriesServerErrorThenSucceeds() throws Exception {
		long id = createMonitor("500 두 번", WEBHOOK);
		DISCORD.reply(500);
		DISCORD.reply(502);
		MonitorStatusChangedMessage down = down(id, "500 두 번", FailureReason.TIMEOUT, null);
		send(down);
		List<FakeDiscordServer.Received> got = DISCORD.await(3, Duration.ofSeconds(20));
		assertThat(got).hasSize(3);
		assertThat(gapMillis(got, 0)).isGreaterThanOrEqualTo(90); // 0.1초
		assertThat(gapMillis(got, 1)).isGreaterThanOrEqualTo(190); // 0.2초 (2배)
		awaitRow(down.eventId());
		assertThat(row(down.eventId())).containsEntry("status", "SENT").containsEntry("attempts", 3);
	}

	@Test
	void waitsRetryAfterOn429() throws Exception {
		long id = createMonitor("429", WEBHOOK);
		DISCORD.reply(429, "{\"message\":\"You are being rate limited.\",\"retry_after\":0.8,\"global\":false}",
				Map.of());
		MonitorStatusChangedMessage down = down(id, "429", FailureReason.TIMEOUT, null);
		send(down);
		List<FakeDiscordServer.Received> got = DISCORD.await(2, Duration.ofSeconds(20));
		assertThat(got).hasSize(2);
		assertThat(gapMillis(got, 0)).isGreaterThanOrEqualTo(780); // 디스코드가 말한 0.8초
		awaitRow(down.eventId());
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
		awaitRow(down.eventId());
		assertThat(row(down.eventId())).containsEntry("status", "FAILED").containsEntry("attempts", 1);

		// 로그·DLQ·기록 어디에도 Webhook 토큰이 없다
		assertThat(dead.value()).doesNotContain(TOKEN);
		assertThat(output.getAll()).contains("알림 FAILED monitor " + id).doesNotContain(TOKEN);
		assertThat((String) row(down.eventId()).get("last_error")).doesNotContain(TOKEN);
	}

	@Test
	void persistentServerErrorFailsAfterMaxAttemptsToDlq() throws Exception {
		long id = createMonitor("계속 500", WEBHOOK);
		for (int i = 0; i < 4; i++) {
			DISCORD.reply(503);
		}
		MonitorStatusChangedMessage down = down(id, "계속 500", FailureReason.TIMEOUT, null);
		send(down);
		assertThat(this.dlq.await(r -> r.value().contains(down.eventId()), Duration.ofSeconds(20))).isPresent();
		assertThat(DISCORD.received()).hasSize(4); // max-attempts=4
		awaitRow(down.eventId());
		assertThat(row(down.eventId())).containsEntry("status", "FAILED").containsEntry("attempts", 4);
		assertThat((String) row(down.eventId()).get("last_error")).startsWith("HTTP 503");
	}

	@Test
	void connectionFailureIsRetriedThenFailed() throws Exception {
		// 디스코드에 연결조차 안 되는 경우: 존재하지 않는 포트로 보내는 sender를 따로 만든다
		NotifierProperties broken = new NotifierProperties(true, "g", 1, "http://127.0.0.1:1", Duration.ofSeconds(1),
				3, Duration.ofMillis(50), Duration.ofMillis(100), Duration.ofSeconds(1), Duration.ofHours(1), "Bocho");
		DiscordSender sender = new DiscordSender(new DiscordClient(broken, this.jsonMapper), broken);
		DiscordSender.Delivery delivery = sender.send(WEBHOOK, "{}");
		assertThat(delivery.success()).isFalse();
		assertThat(delivery.attempts()).isEqualTo(3);
		assertThat(delivery.httpStatus()).isNull();
		assertThat(delivery.error()).startsWith("연결 실패").doesNotContain(TOKEN);
	}

	// ---------- 순서 ----------

	@Test
	void recoveryWaitsUntilDownFinishesRetrying() throws Exception {
		long id = createMonitor("순서", WEBHOOK);
		DISCORD.reply(500);
		DISCORD.reply(500);
		send(down(id, "순서", FailureReason.TIMEOUT, null)); // 2번 실패 후 3번째 성공
		send(recovery(id, "순서", 60L)); // DOWN 재시도 중에 도착
		List<FakeDiscordServer.Received> got = DISCORD.await(4, Duration.ofSeconds(20));
		assertThat(got).hasSize(4);
		assertThat(got.subList(0, 3)).allMatch(r -> r.body().contains("[장애]"));
		assertThat(got.get(3).body()).contains("[복구]"); // 복구는 장애가 실제로 나간 뒤
	}

	// ---------- 보내지 않는 경우 ----------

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
		awaitRow(fresh.eventId());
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

	void awaitRow(String eventId) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (count("SELECT COUNT(*) FROM notification WHERE event_id = ?", eventId) == 0
				&& System.nanoTime() < deadline) {
			Thread.sleep(50);
		}
	}

	Map<String, Object> row(String eventId) {
		return this.jdbc.queryForMap("SELECT * FROM notification WHERE event_id = ?", eventId);
	}

	long count(String sql, Object arg) {
		Long value = this.jdbc.queryForObject(sql, Long.class, arg);
		return (value != null) ? value : 0;
	}

	static long gapMillis(List<FakeDiscordServer.Received> got, int index) {
		return (got.get(index + 1).nanoTime() - got.get(index).nanoTime()) / 1_000_000;
	}

}
