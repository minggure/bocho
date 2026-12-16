package com.bocho.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;

import com.bocho.TestcontainersConfiguration;
import com.bocho.schedule.MutableClock;

/**
 * 조회 API 통합 테스트 (Testcontainers MySQL·Redis). 시계를 고정하고, 기록은 JDBC로 직접 넣어 시각을 정확히 맞춘다.
 * 지금 = 2026-12-09 12:00 (한국 시각).
 */
@SpringBootTest(properties = { "bocho.scheduler.enabled=false", "bocho.query.cache-retry-after=1s" })
@Import(TestcontainersConfiguration.class)
class QueryApiTests {

	static final Instant T0 = Instant.parse("2026-12-09T03:00:00Z");

	static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	static final LocalDateTime NOW = LocalDateTime.ofInstant(T0, SEOUL);

	static final String WEBHOOK_TOKEN = "SecretToken_abc-XYZ9";

	static final String WEBHOOK = "https://discord.com/api/webhooks/123456789012345678/" + WEBHOOK_TOKEN;

	@TestConfiguration(proxyBeanMethods = false)
	static class ClockTestConfiguration {

		@Bean
		@Primary
		MutableClock testClock() {
			return new MutableClock(T0, SEOUL);
		}

	}

	@Autowired
	WebApplicationContext context;

	@Autowired
	MutableClock clock;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	DashboardService dashboardService;

	@Autowired
	DashboardCache cache;

	@Autowired
	@Qualifier("redisContainer")
	GenericContainer<?> redisContainer;

	MockMvc mvc;

	@BeforeEach
	void setUp() {
		this.mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
		this.clock.set(T0);
		this.jdbc.update("DELETE FROM monitor");
		this.redis.delete(DashboardCache.KEY);
	}

	// ---------- 정지 이력 ----------

	@Test
	void pauseAndResumeAreRecordedAndDuplicatePauseAddsNoRow() throws Exception {
		long id = insertMonitor("정지 이력", true, "UP", NOW.minusDays(2), null);

		at(NOW.minusHours(1));
		this.mvc.perform(patch("/api/monitors/{id}/pause", id)).andExpect(status().isOk());
		this.mvc.perform(patch("/api/monitors/{id}/pause", id)).andExpect(status().isOk()); // 이미 정지 → 새 행 없음
		List<Map<String, Object>> rows = pauses(id);
		assertThat(rows).hasSize(1);
		assertThat(rows.get(0).get("paused_at")).isEqualTo(NOW.minusHours(1));
		assertThat(rows.get(0).get("resumed_at")).isNull();

		at(NOW.minusMinutes(30));
		this.mvc.perform(patch("/api/monitors/{id}/resume", id)).andExpect(status().isOk());
		this.mvc.perform(patch("/api/monitors/{id}/resume", id)).andExpect(status().isOk()); // 이미 활성 → 그대로
		rows = pauses(id);
		assertThat(rows).hasSize(1);
		assertThat(rows.get(0).get("resumed_at")).isEqualTo(NOW.minusMinutes(30));

		at(NOW.minusMinutes(10));
		this.mvc.perform(patch("/api/monitors/{id}/pause", id)).andExpect(status().isOk());
		at(NOW.minusMinutes(5));
		this.mvc.perform(patch("/api/monitors/{id}/resume", id)).andExpect(status().isOk());
		rows = pauses(id);
		assertThat(rows).hasSize(2);
		assertThat(rows.get(1).get("paused_at")).isEqualTo(NOW.minusMinutes(10));
		assertThat(rows.get(1).get("resumed_at")).isEqualTo(NOW.minusMinutes(5));

		// 진행 중 장애(2시간 전부터) 중 정지 35분 → 장애 85분, 감시 = 24시간 − 35분
		insertIncident(id, NOW.minusHours(2), null, "TIMEOUT");
		at(NOW);
		this.mvc.perform(get("/api/monitors/{id}/uptime", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.periods[0].range").value("24h"))
			.andExpect(jsonPath("$.periods[0].pausedSeconds").value(2100))
			.andExpect(jsonPath("$.periods[0].downtimeSeconds").value(5100))
			.andExpect(jsonPath("$.periods[0].monitoredSeconds").value(84300))
			// (84300 − 5100) / 84300 = 93.950… → 93.95
			.andExpect(jsonPath("$.periods[0].uptimePercent").value(93.95));

		// 모니터를 지우면 정지 이력도 함께 지워진다
		this.jdbc.update("DELETE FROM monitor WHERE id = ?", id);
		assertThat(pauses(id)).isEmpty();
	}

	// ---------- 가동률 ----------

	@Test
	void uptimeForThreePeriods() throws Exception {
		long id = insertMonitor("가동률", true, "UP", NOW.minusDays(2), null);
		insertIncident(id, NOW.minusHours(3), NOW.minusHours(2), "TIMEOUT");

		this.mvc.perform(get("/api/monitors/{id}/uptime", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.monitorId").value(id))
			.andExpect(jsonPath("$.calculatedAt").value("2026-12-09T12:00:00+09:00"))
			.andExpect(jsonPath("$.periods[*].range").value(contains("24h", "7d", "30d")))
			.andExpect(jsonPath("$.periods[0].from").value("2026-12-08T12:00:00+09:00"))
			.andExpect(jsonPath("$.periods[0].uptimePercent").value(95.83))
			.andExpect(jsonPath("$.periods[0].downtimeSeconds").value(3600))
			.andExpect(jsonPath("$.periods[0].incidentCount").value(1))
			// 7일·30일: 등록한 지 2일 → 감시 172800초. (172800 − 3600) / 172800 = 97.916… → 97.91
			.andExpect(jsonPath("$.periods[1].monitoredSeconds").value(172800))
			.andExpect(jsonPath("$.periods[1].uptimePercent").value(97.91))
			.andExpect(jsonPath("$.periods[2].uptimePercent").value(97.91));
	}

	@Test
	void uptimeIsNullWhenPausedWholePeriodAndNewMonitorCountsFromCreation() throws Exception {
		long paused = insertMonitor("계속 정지", false, "UP", NOW.minusDays(3), null);
		this.jdbc.update("INSERT INTO monitor_pause (monitor_id, paused_at) VALUES (?, ?)", paused, NOW.minusDays(2));
		this.mvc.perform(get("/api/monitors/{id}/uptime", paused))
			.andExpect(jsonPath("$.periods[0].uptimePercent").value(nullValue()))
			.andExpect(jsonPath("$.periods[0].monitoredSeconds").value(0))
			// 7일: 등록 3일 전, 마지막 2일 정지 → 1일 감시, 장애 없음
			.andExpect(jsonPath("$.periods[1].monitoredSeconds").value(86400))
			.andExpect(jsonPath("$.periods[1].uptimePercent").value(100.0));

		long fresh = insertMonitor("새 모니터", true, "UP", NOW.minusHours(1), null);
		insertIncident(fresh, NOW.minusMinutes(30), NOW.minusMinutes(15), "CONNECTION_REFUSED");
		this.mvc.perform(get("/api/monitors/{id}/uptime", fresh))
			.andExpect(jsonPath("$.periods[0].monitoredSeconds").value(3600))
			.andExpect(jsonPath("$.periods[0].uptimePercent").value(75.0));
	}

	// ---------- 확인 기록 ----------

	@Test
	void checksArePagedNewestFirstAndFiltered() throws Exception {
		long id = insertMonitor("확인 기록", true, "UP", NOW.minusDays(1), null);
		long other = insertMonitor("다른 모니터", true, "UP", NOW.minusDays(1), null);
		for (int minute = 1; minute <= 5; minute++) {
			boolean ok = minute % 2 == 1; // 2분 전, 4분 전 = 실패
			insertCheck(id, NOW.minusMinutes(minute), ok, 10L * minute, ok ? null : "TIMEOUT");
		}
		insertCheck(other, NOW.minusSeconds(10), true, 1, null);

		this.mvc.perform(get("/api/monitors/{id}/checks", id).param("size", "2"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(2)))
			.andExpect(jsonPath("$.content[0].checkedAt").value("2026-12-09T11:59:00+09:00"))
			.andExpect(jsonPath("$.content[0].responseTimeMs").value(10))
			.andExpect(jsonPath("$.content[0].failureReason").value(nullValue()))
			.andExpect(jsonPath("$.content[1].checkedAt").value("2026-12-09T11:58:00+09:00"))
			.andExpect(jsonPath("$.totalElements").value(5))
			.andExpect(jsonPath("$.totalPages").value(3));
		this.mvc.perform(get("/api/monitors/{id}/checks", id).param("page", "2").param("size", "2"))
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].checkedAt").value("2026-12-09T11:55:00+09:00"));

		this.mvc.perform(get("/api/monitors/{id}/checks", id).param("success", "false"))
			.andExpect(jsonPath("$.totalElements").value(2))
			.andExpect(jsonPath("$.content[0].success").value(false))
			.andExpect(jsonPath("$.content[0].failureReason").value("TIMEOUT"))
			.andExpect(jsonPath("$.content[0].failureReasonText").value("응답 시간 초과"));

		// from 포함, to 미포함 → 3분 전, 2분 전
		this.mvc.perform(get("/api/monitors/{id}/checks", id).param("from", "2026-12-09T11:57:00+09:00")
			.param("to", "2026-12-09T11:59:00+09:00"))
			.andExpect(jsonPath("$.totalElements").value(2))
			.andExpect(jsonPath("$.content[0].checkedAt").value("2026-12-09T11:58:00+09:00"))
			.andExpect(jsonPath("$.content[1].checkedAt").value("2026-12-09T11:57:00+09:00"));
		// UTC로 보내도 같은 순간
		this.mvc.perform(get("/api/monitors/{id}/checks", id).param("from", "2026-12-09T02:57:00Z")
			.param("to", "2026-12-09T02:59:00Z")).andExpect(jsonPath("$.totalElements").value(2));
	}

	@Test
	void badRequestsAndUnknownMonitor() throws Exception {
		long id = insertMonitor("검사", true, "UP", NOW.minusDays(1), null);
		this.mvc.perform(get("/api/monitors/{id}/checks", id).param("from", "2026-12-09T12:00:00+09:00")
			.param("to", "2026-12-09T11:00:00+09:00"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		this.mvc.perform(get("/api/monitors/{id}/checks", id).param("from", "어제"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("from"));
		this.mvc.perform(get("/api/monitors/{id}/checks", id).param("size", "101"))
			.andExpect(status().isBadRequest());
		this.mvc.perform(get("/api/monitors/{id}/response-times", id).param("range", "1y"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.message").value("range는 24h, 7d, 30d 중 하나여야 합니다."));
		this.mvc.perform(get("/api/incidents").param("status", "FOO"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));

		long missing = id + 1000;
		for (String path : List.of("uptime", "checks", "response-times", "incidents")) {
			this.mvc.perform(get("/api/monitors/{id}/" + path, missing))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("MONITOR_NOT_FOUND"));
		}
	}

	// ---------- 응답 시간 그래프 ----------

	@Test
	void responseTimesAreGroupedIntoBucketsIncludingEmptyOnes() throws Exception {
		long id = insertMonitor("그래프", true, "UP", NOW.minusDays(40), null);
		insertCheck(id, NOW.minusDays(1).minusSeconds(1), true, 9999, null); // 첫 구간 전 → 빠짐
		insertCheck(id, NOW.minusDays(1), true, 70, null); // 첫 구간(경계 포함)
		insertCheck(id, NOW.minusMinutes(5).minusSeconds(1), true, 50, null); // 11:54:59 → 11:50 구간
		insertCheck(id, NOW.minusMinutes(5), true, 100, null); // 11:55:00 → 11:55 구간 (경계는 뒤 구간)
		insertCheck(id, NOW.minusSeconds(150), true, 200, null); // 11:57:30
		insertCheck(id, NOW.minusSeconds(1), false, 5000, "TIMEOUT"); // 실패는 평균·최대에서 빠짐

		this.mvc.perform(get("/api/monitors/{id}/response-times", id).param("range", "24h"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.range").value("24h"))
			.andExpect(jsonPath("$.bucketMinutes").value(5))
			.andExpect(jsonPath("$.from").value("2026-12-08T12:00:00+09:00"))
			.andExpect(jsonPath("$.buckets", hasSize(289)))
			.andExpect(jsonPath("$.buckets[0].start").value("2026-12-08T12:00:00+09:00"))
			.andExpect(jsonPath("$.buckets[0].checks").value(1))
			.andExpect(jsonPath("$.buckets[0].avgResponseTimeMs").value(70))
			.andExpect(jsonPath("$.buckets[1].checks").value(0))
			.andExpect(jsonPath("$.buckets[1].avgResponseTimeMs").value(nullValue()))
			.andExpect(jsonPath("$.buckets[286].start").value("2026-12-09T11:50:00+09:00"))
			.andExpect(jsonPath("$.buckets[286].avgResponseTimeMs").value(50))
			.andExpect(jsonPath("$.buckets[287].start").value("2026-12-09T11:55:00+09:00"))
			.andExpect(jsonPath("$.buckets[287].checks").value(3))
			.andExpect(jsonPath("$.buckets[287].failures").value(1))
			.andExpect(jsonPath("$.buckets[287].avgResponseTimeMs").value(150))
			.andExpect(jsonPath("$.buckets[287].maxResponseTimeMs").value(200))
			.andExpect(jsonPath("$.buckets[288].start").value("2026-12-09T12:00:00+09:00"));

		this.mvc.perform(get("/api/monitors/{id}/response-times", id).param("range", "7d"))
			.andExpect(jsonPath("$.bucketMinutes").value(60))
			.andExpect(jsonPath("$.buckets", hasSize(169)));
		MvcResult month = this.mvc.perform(get("/api/monitors/{id}/response-times", id).param("range", "30d"))
			.andExpect(jsonPath("$.bucketMinutes").value(360))
			.andExpect(jsonPath("$.from").value("2026-11-09T12:00:00+09:00"))
			.andExpect(jsonPath("$.buckets", hasSize(121)))
			// 6시간 구간: 마지막(12:00 시작)은 12:00:00 정각까지만이라 비어 있고, 바로 앞 06:00~12:00 구간에 4개
			.andExpect(jsonPath("$.buckets[119].checks").value(4))
			.andReturn();
		// 30일이어도 응답은 작다 (구간 121개)
		assertThat(month.getResponse().getContentAsByteArray().length).isLessThan(20_000);
	}

	// ---------- 장애 이력 ----------

	@Test
	void incidentsPerMonitorAndOverallWithOpenFilter() throws Exception {
		long x = insertMonitor("웹 서버 1호기", true, "DOWN", NOW.minusDays(1), null);
		long y = insertMonitor("웹 서버 2호기", true, "UP", NOW.minusDays(1), null);
		insertIncident(x, NOW.minusHours(5), NOW.minusHours(5).plusSeconds(243), "CONNECTION_REFUSED");
		insertIncident(x, NOW.minusHours(1), null, "TIMEOUT");
		insertIncident(y, NOW.minusHours(2), NOW.minusMinutes(90), "UNEXPECTED_STATUS");

		this.mvc.perform(get("/api/monitors/{id}/incidents", x))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalElements").value(2))
			.andExpect(jsonPath("$.content[0].ongoing").value(true))
			.andExpect(jsonPath("$.content[0].startedAt").value("2026-12-09T11:00:00+09:00"))
			.andExpect(jsonPath("$.content[0].endedAt").value(nullValue()))
			.andExpect(jsonPath("$.content[0].durationSeconds").value(3600))
			.andExpect(jsonPath("$.content[0].durationText").value("1시간"))
			.andExpect(jsonPath("$.content[0].failureReasonText").value("응답 시간 초과"))
			.andExpect(jsonPath("$.content[1].ongoing").value(false))
			.andExpect(jsonPath("$.content[1].durationSeconds").value(243))
			.andExpect(jsonPath("$.content[1].durationText").value("4분 3초"))
			.andExpect(jsonPath("$.content[1].failureReason").value("CONNECTION_REFUSED"))
			.andExpect(jsonPath("$.content[1].failureReasonText").value("연결 거부 (포트 닫힘)"));

		this.mvc.perform(get("/api/incidents"))
			.andExpect(jsonPath("$.totalElements").value(3))
			.andExpect(jsonPath("$.content[0].monitorName").value("웹 서버 1호기"))
			.andExpect(jsonPath("$.content[1].monitorName").value("웹 서버 2호기"))
			.andExpect(jsonPath("$.content[2].durationText").value("4분 3초"));
		this.mvc.perform(get("/api/incidents").param("status", "OPEN"))
			.andExpect(jsonPath("$.totalElements").value(1))
			.andExpect(jsonPath("$.content[0].monitorId").value(x))
			.andExpect(jsonPath("$.content[0].ongoing").value(true));
		this.mvc.perform(get("/api/incidents").param("status", "closed").param("size", "1"))
			.andExpect(jsonPath("$.totalElements").value(2))
			.andExpect(jsonPath("$.totalPages").value(2))
			.andExpect(jsonPath("$.content[0].monitorName").value("웹 서버 2호기"));
	}

	// ---------- 대시보드 ----------

	@Test
	void dashboardSummaryAndMonitorRowsAndCache() throws Exception {
		long up = insertMonitor("정상 서버", true, "UP", NOW.minusDays(2), WEBHOOK);
		long down = insertMonitor("고장 서버", true, "DOWN", NOW.minusDays(2), null);
		long paused = insertMonitor("정지 서버", false, "UP", NOW.minusDays(2), null);
		long fresh = insertMonitor("방금 등록", true, "UNKNOWN", NOW, null);
		insertCheck(up, NOW.minusSeconds(10), true, 42, null);
		insertCheck(down, NOW.minusSeconds(20), false, 5000, "TIMEOUT");
		insertIncident(down, NOW.minusHours(1), null, "TIMEOUT");
		this.jdbc.update("INSERT INTO monitor_pause (monitor_id, paused_at) VALUES (?, ?)", paused, NOW.minusHours(3));
		this.jdbc.update("""
				INSERT INTO notification (event_id, monitor_id, kind, status, attempts, last_error, created_at)
				VALUES (?, ?, 'DOWN', 'FAILED', 5, 'HTTP 503', ?)""", UUID.randomUUID().toString(), down, NOW);

		MvcResult first = this.mvc.perform(get("/api/dashboard"))
			.andExpect(status().isOk())
			.andExpect(header().string("X-Cache", "MISS"))
			.andExpect(jsonPath("$.generatedAt").value("2026-12-09T12:00:00+09:00"))
			.andExpect(jsonPath("$.summary.total").value(4))
			.andExpect(jsonPath("$.summary.up").value(1))
			.andExpect(jsonPath("$.summary.down").value(1))
			.andExpect(jsonPath("$.summary.unknown").value(1))
			.andExpect(jsonPath("$.summary.paused").value(1))
			.andExpect(jsonPath("$.summary.openIncidents").value(1))
			.andExpect(jsonPath("$.summary.failedNotifications").value(1))
			.andExpect(jsonPath("$.monitors[0].id").value(up))
			.andExpect(jsonPath("$.monitors[0].hasDiscordWebhook").value(true))
			.andExpect(jsonPath("$.monitors[0].lastCheckedAt").value("2026-12-09T11:59:50+09:00"))
			.andExpect(jsonPath("$.monitors[0].lastResponseTimeMs").value(42))
			.andExpect(jsonPath("$.monitors[0].lastCheckSuccess").value(true))
			.andExpect(jsonPath("$.monitors[0].uptime24h").value(100.0))
			.andExpect(jsonPath("$.monitors[0].ongoingIncidentStartedAt").value(nullValue()))
			.andExpect(jsonPath("$.monitors[1].status").value("DOWN"))
			.andExpect(jsonPath("$.monitors[1].lastCheckSuccess").value(false))
			.andExpect(jsonPath("$.monitors[1].uptime24h").value(95.83))
			.andExpect(jsonPath("$.monitors[1].ongoingIncidentStartedAt").value("2026-12-09T11:00:00+09:00"))
			.andExpect(jsonPath("$.monitors[2].paused").value(true))
			.andExpect(jsonPath("$.monitors[2].uptime24h").value(100.0))
			.andExpect(jsonPath("$.monitors[3].uptime24h").value(nullValue()))
			.andExpect(jsonPath("$.monitors[3].lastCheckedAt").value(nullValue()))
			.andReturn();
		String body = first.getResponse().getContentAsString();
		assertThat(body).doesNotContain(WEBHOOK_TOKEN).doesNotContain("webhooks");
		assertThat(first.getResponse().getContentType()).startsWith("application/json");

		// 두 번째는 캐시. 캐시에 넣은 그대로(+09:00 유지, 한글 그대로)
		MvcResult second = this.mvc.perform(get("/api/dashboard"))
			.andExpect(header().string("X-Cache", "HIT"))
			.andExpect(jsonPath("$.monitors[1].name").value("고장 서버"))
			.andReturn();
		assertThat(second.getResponse().getContentAsString()).isEqualTo(body);
		assertThat(this.redis.getExpire(DashboardCache.KEY)).isBetween(1L, 5L);

		// 정지하면 캐시를 바로 지운다 → 다음 요청은 새로 계산
		this.mvc.perform(patch("/api/monitors/{id}/pause", up)).andExpect(status().isOk());
		this.mvc.perform(get("/api/dashboard"))
			.andExpect(header().string("X-Cache", "MISS"))
			.andExpect(jsonPath("$.monitors[0].paused").value(true))
			.andExpect(jsonPath("$.summary.paused").value(2));
		// 삭제도
		this.mvc.perform(get("/api/dashboard")).andExpect(header().string("X-Cache", "HIT"));
		this.mvc.perform(delete("/api/monitors/{id}", fresh)).andExpect(status().isNoContent());
		this.mvc.perform(get("/api/dashboard"))
			.andExpect(header().string("X-Cache", "MISS"))
			.andExpect(jsonPath("$.summary.total").value(3));
	}

	@Test
	void otherApisNeverExposeWebhook() throws Exception {
		long id = insertMonitor("Webhook 있음", true, "DOWN", NOW.minusDays(1), WEBHOOK);
		insertCheck(id, NOW.minusSeconds(10), false, 1, "TIMEOUT");
		insertIncident(id, NOW.minusHours(1), null, "TIMEOUT");
		for (String path : List.of("/api/dashboard", "/api/incidents", "/api/monitors/" + id + "/uptime",
				"/api/monitors/" + id + "/checks", "/api/monitors/" + id + "/response-times",
				"/api/monitors/" + id + "/incidents")) {
			String body = this.mvc.perform(get(path))
				.andExpect(status().isOk())
				.andReturn()
				.getResponse()
				.getContentAsString();
			assertThat(body).as(path).doesNotContain(WEBHOOK_TOKEN);
		}
	}

	/** Redis가 응답하지 않아도(멈춤) 대시보드는 DB에서 계산해 200. 기다림은 cache-timeout(300ms) 정도 */
	@Test
	void dashboardWorksWhileRedisIsFrozen() throws Exception {
		long id = insertMonitor("Redis 없이", true, "UP", NOW.minusDays(1), null);
		var docker = this.redisContainer.getDockerClient();
		docker.pauseContainerCmd(this.redisContainer.getContainerId()).exec();
		try {
			long start = System.nanoTime();
			this.mvc.perform(get("/api/dashboard"))
				.andExpect(status().isOk())
				.andExpect(header().string("X-Cache", "MISS"))
				.andExpect(jsonPath("$.monitors[0].id").value(id));
			assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));

			// 실패 뒤에는 Redis를 건너뛰므로 기다리지 않는다. 캐시 지우기 실패도 예외 없이 넘어간다
			// (모니터 정지 API는 스케줄·실패 횟수용 Redis 호출이 따로 있어 여기서 부르지 않는다 — 02 참고)
			start = System.nanoTime();
			this.mvc.perform(get("/api/dashboard")).andExpect(status().isOk());
			assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(250));
			this.cache.evict();
			this.jdbc.update("UPDATE monitor SET status = 'DOWN' WHERE id = ?", id);
			this.mvc.perform(get("/api/dashboard"))
				.andExpect(status().isOk())
				.andExpect(header().string("X-Cache", "MISS"))
				.andExpect(jsonPath("$.monitors[0].status").value("DOWN"));
		}
		finally {
			docker.unpauseContainerCmd(this.redisContainer.getContainerId()).exec();
		}
		// Redis가 돌아오면 (건너뛰기 1초가 지난 뒤) 다시 캐시를 쓴다
		Thread.sleep(1200);
		this.redis.delete(DashboardCache.KEY);
		this.mvc.perform(get("/api/dashboard")).andExpect(header().string("X-Cache", "MISS"));
		this.mvc.perform(get("/api/dashboard")).andExpect(header().string("X-Cache", "HIT"));
	}

	// ---------- N+1 ----------

	/** 모니터가 2대든 20대든 대시보드 계산의 SELECT 수는 같다 (5번) */
	@Test
	void dashboardQueryCountDoesNotGrowWithMonitors() {
		for (int i = 0; i < 2; i++) {
			long id = insertMonitor("모니터 " + i, true, "UP", NOW.minusDays(1), null);
			insertCheck(id, NOW.minusSeconds(5), true, 10, null);
		}
		long withTwo = selectsDuring(() -> this.dashboardService.compute());
		for (int i = 2; i < 20; i++) {
			long id = insertMonitor("모니터 " + i, true, (i % 3 == 0) ? "DOWN" : "UP", NOW.minusDays(1), null);
			insertCheck(id, NOW.minusSeconds(5), true, 10, null);
			if (i % 3 == 0) {
				insertIncident(id, NOW.minusHours(1), null, "TIMEOUT");
			}
		}
		long withTwenty = selectsDuring(() -> assertThat(this.dashboardService.compute().monitors()).hasSize(20));
		assertThat(withTwo).isEqualTo(5);
		assertThat(withTwenty).isEqualTo(5);
	}

	// ---------- 도우미 ----------

	void at(LocalDateTime time) {
		this.clock.set(time.atZone(SEOUL).toInstant());
	}

	long selectsDuring(Runnable action) {
		long before = comSelect();
		action.run();
		return comSelect() - before;
	}

	long comSelect() {
		return Long.parseLong(
				this.jdbc.queryForObject("SHOW GLOBAL STATUS LIKE 'Com_select'", (rs, n) -> rs.getString("Value")));
	}

	long insertMonitor(String name, boolean enabled, String status, LocalDateTime createdAt, String webhook) {
		GeneratedKeyHolder keys = new GeneratedKeyHolder();
		this.jdbc.update(connection -> {
			PreparedStatement ps = connection.prepareStatement("""
					INSERT INTO monitor (name, type, target, interval_seconds, timeout_seconds, discord_webhook_url,
					                     enabled, status, created_at, updated_at)
					VALUES (?, 'TCP', '10.0.0.11:8080', 60, 5, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
			ps.setString(1, name);
			ps.setString(2, webhook);
			ps.setBoolean(3, enabled);
			ps.setString(4, status);
			ps.setObject(5, createdAt);
			ps.setObject(6, createdAt);
			return ps;
		}, keys);
		return keys.getKey().longValue();
	}

	void insertCheck(long monitorId, LocalDateTime checkedAt, boolean success, long ms, String reason) {
		this.jdbc.update("""
				INSERT INTO check_result (monitor_id, request_id, success, status_code, response_time_ms, failure_reason,
				                          error_message, scheduled_at, checked_at, created_at)
				VALUES (?, ?, ?, NULL, ?, ?, ?, ?, ?, ?)""", monitorId, UUID.randomUUID().toString(), success, ms, reason,
				success ? null : "Read timed out", checkedAt, checkedAt, checkedAt);
		this.jdbc.update("UPDATE monitor SET last_checked_at = GREATEST(COALESCE(last_checked_at, ?), ?) WHERE id = ?",
				checkedAt, checkedAt, monitorId);
	}

	void insertIncident(long monitorId, LocalDateTime start, LocalDateTime end, String reason) {
		this.jdbc.update("""
				INSERT INTO incident (monitor_id, started_at, ended_at, failure_reason, error_message)
				VALUES (?, ?, ?, ?, 'Read timed out')""", monitorId, start, end, reason);
	}

	List<Map<String, Object>> pauses(long monitorId) {
		return this.jdbc.queryForList("SELECT paused_at, resumed_at FROM monitor_pause WHERE monitor_id = ? ORDER BY id",
				monitorId);
	}

}
