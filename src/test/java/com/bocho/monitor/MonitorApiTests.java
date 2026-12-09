package com.bocho.monitor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.bocho.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;

/**
 * 모니터 API 통합 테스트 (Testcontainers MySQL + Flyway 스키마).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class MonitorApiTests {

	private static final String WEBHOOK = "https://discord.com/api/webhooks/123456789012345678/SecretToken_abc-XYZ9";

	private static final String WEBHOOK_TOKEN = "SecretToken_abc-XYZ9";

	@Autowired
	WebApplicationContext context;

	@Autowired
	JdbcTemplate jdbcTemplate;

	MockMvc mvc;

	@BeforeEach
	void setUp() {
		this.mvc = MockMvcBuilders.webAppContextSetup(this.context).build();
		this.jdbcTemplate.update("DELETE FROM monitor");
	}

	// ---------- 스키마 ----------

	@Test
	void flywayAppliedV1() {
		Integer applied = this.jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = 1", Integer.class);
		assertThat(applied).isEqualTo(1);
	}

	// ---------- 정상 흐름 ----------

	@Test
	void crudAndPauseResumeFlow() throws Exception {
		MvcResult created = this.mvc
			.perform(post("/api/monitors").contentType(MediaType.APPLICATION_JSON).content("""
					{"name":"내 블로그","type":"HTTP","target":"https://myblog.com/health","intervalSeconds":60,
					 "discordWebhookUrl":"%s","status":"DOWN"}""".formatted(WEBHOOK)))
			.andExpect(status().isCreated())
			.andExpect(header().string("Location", containsString("/api/monitors/")))
			.andExpect(jsonPath("$.name").value("내 블로그"))
			.andExpect(jsonPath("$.timeoutSeconds").value(5))
			.andExpect(jsonPath("$.expectedStatusMin").value(200))
			.andExpect(jsonPath("$.expectedStatusMax").value(299))
			.andExpect(jsonPath("$.enabled").value(true))
			.andExpect(jsonPath("$.status").value("UNKNOWN")) // status는 보내도 무시
			.andExpect(jsonPath("$.lastCheckedAt").value(nullValue())) // 아직 확인 전 (5단계 결과처리기가 채움)
			.andExpect(jsonPath("$.statusChangedAt").value(nullValue()))
			.andExpect(jsonPath("$.hasDiscordWebhook").value(true))
			.andExpect(jsonPath("$.discordWebhookMasked").value("https://discord.com/api/webhooks/****XYZ9"))
			.andReturn();
		String body = created.getResponse().getContentAsString();
		assertThat(body).doesNotContain(WEBHOOK_TOKEN).doesNotContain("123456789012345678");
		long id = ((Number) JsonPath.read(body, "$.id")).longValue();
		assertThat(created.getResponse().getHeader("Location")).endsWith("/api/monitors/" + id);

		this.mvc.perform(get("/api/monitors/{id}", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(id))
			.andExpect(content -> assertThat(content.getResponse().getContentAsString()).doesNotContain(WEBHOOK_TOKEN));

		// PUT: TCP로 변경, Webhook 생략 → 기존 값 유지, 기대 응답 코드는 HTTP가 아니므로 무시
		this.mvc.perform(put("/api/monitors/{id}", id).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"DB","type":"TCP","target":"db.myserver.com:5432","intervalSeconds":30,"timeoutSeconds":10,
				 "expectedStatusMin":200,"expectedStatusMax":204,"status":"UP"}"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.type").value("TCP"))
			.andExpect(jsonPath("$.timeoutSeconds").value(10))
			.andExpect(jsonPath("$.expectedStatusMin").value(nullValue()))
			.andExpect(jsonPath("$.expectedStatusMax").value(nullValue()))
			.andExpect(jsonPath("$.status").value("UNKNOWN"))
			.andExpect(jsonPath("$.hasDiscordWebhook").value(true));
		assertThat(webhookInDb(id)).isEqualTo(WEBHOOK);
		assertThat(this.jdbcTemplate.queryForObject("SELECT expected_status_min FROM monitor WHERE id = ?",
				Integer.class, id))
			.isNull();

		// PUT: Webhook 빈 문자열 → 삭제
		this.mvc.perform(put("/api/monitors/{id}", id).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"DB","type":"TCP","target":"db.myserver.com:5432","intervalSeconds":30,"discordWebhookUrl":""}"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.hasDiscordWebhook").value(false))
			.andExpect(jsonPath("$.discordWebhookMasked").value(nullValue()));
		assertThat(webhookInDb(id)).isNull();

		this.mvc.perform(patch("/api/monitors/{id}/pause", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.enabled").value(false));
		this.mvc.perform(patch("/api/monitors/{id}/pause", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.enabled").value(false));
		this.mvc.perform(patch("/api/monitors/{id}/resume", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.enabled").value(true));
		this.mvc.perform(patch("/api/monitors/{id}/resume", id))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.enabled").value(true));

		this.mvc.perform(delete("/api/monitors/{id}", id)).andExpect(status().isNoContent());
		this.mvc.perform(get("/api/monitors/{id}", id)).andExpect(status().isNotFound());
		assertThat(this.jdbcTemplate.queryForObject("SELECT COUNT(*) FROM monitor", Integer.class)).isZero();
	}

	@Test
	void listIsNewestFirstAndPaged() throws Exception {
		for (int i = 1; i <= 3; i++) {
			create("""
					{"name":"m%d","type":"PING","target":"8.8.8.8","intervalSeconds":60}""".formatted(i))
				.andExpect(status().isCreated());
		}
		this.mvc.perform(get("/api/monitors").param("page", "0").param("size", "2"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(2)))
			.andExpect(jsonPath("$.content[0].name").value("m3"))
			.andExpect(jsonPath("$.content[1].name").value("m2"))
			.andExpect(jsonPath("$.page").value(0))
			.andExpect(jsonPath("$.size").value(2))
			.andExpect(jsonPath("$.totalElements").value(3))
			.andExpect(jsonPath("$.totalPages").value(2));
		this.mvc.perform(get("/api/monitors").param("page", "1").param("size", "2"))
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].name").value("m1"));
		this.mvc.perform(get("/api/monitors").param("size", "0"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"))
			.andExpect(jsonPath("$.fieldErrors[0].field").value("size"));
	}

	// ---------- target 형식 ----------

	@ParameterizedTest
	@CsvSource({ "HTTP, https://myblog.com/health", "HTTP, http://localhost:8080", "HTTP, https://1.2.3.4/a?b=c",
			"TCP, db.myserver.com:5432", "TCP, 10.0.0.1:65535", "TCP, '[2001:db8::1]:443'", "PING, 8.8.8.8",
			"PING, myserver.com", "PING, 2001:db8::1" })
	void validTargetsAreAccepted(String type, String target) throws Exception {
		create(monitorJson(type, target, 60)).andExpect(status().isCreated());
	}

	@ParameterizedTest
	@CsvSource({ "HTTP, ftp://myblog.com", "HTTP, myblog.com/health", "HTTP, https://", "HTTP, 'https://my blog.com'",
			"TCP, db.myserver.com", "TCP, db.myserver.com:0", "TCP, db.myserver.com:65536", "TCP, :5432",
			"TCP, https://db.com:5432", "PING, 8.8.8.8:80", "PING, myserver.com/path", "PING, 999.1.1.1",
			"PING, https://myserver.com" })
	void invalidTargetsAreRejected(String type, String target) throws Exception {
		create(monitorJson(type, target, 60)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"))
			.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("target")));
	}

	// ---------- 숫자 범위 ----------

	@Test
	void intervalBounds() throws Exception {
		create(monitorJson("PING", "8.8.8.8", 29)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("intervalSeconds"))
			.andExpect(jsonPath("$.fieldErrors[0].message").value("30 이상이어야 합니다."));
		create(monitorJson("PING", "8.8.8.8", 30)).andExpect(status().isCreated());
		create(monitorJson("PING", "8.8.8.8", 86400)).andExpect(status().isCreated());
		create(monitorJson("PING", "8.8.8.8", 86401)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("intervalSeconds"));
	}

	@Test
	void timeoutMustBeLessThanInterval() throws Exception {
		create("""
				{"name":"t","type":"PING","target":"8.8.8.8","intervalSeconds":30,"timeoutSeconds":30}""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("timeoutSeconds"));
		create("""
				{"name":"t","type":"PING","target":"8.8.8.8","intervalSeconds":30,"timeoutSeconds":29}""")
			.andExpect(status().isCreated());
	}

	@Test
	void expectedStatusMinMustNotExceedMax() throws Exception {
		create("""
				{"name":"t","type":"HTTP","target":"https://a.com","intervalSeconds":60,
				 "expectedStatusMin":300,"expectedStatusMax":200}""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("expectedStatusMin"));
		create("""
				{"name":"t","type":"HTTP","target":"https://a.com","intervalSeconds":60,"expectedStatusMax":99}""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("expectedStatusMax")));
	}

	@Test
	void requiredFieldsAndMalformedJson() throws Exception {
		create("{}").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("name")))
			.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("type")))
			.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("target")))
			.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("intervalSeconds")));
		create("{\"name\":").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		create(monitorJson("FOO", "8.8.8.8", 60)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
	}

	// ---------- Webhook ----------

	@ParameterizedTest
	@CsvSource({ "https://example.com/api/webhooks/1/abc", "http://discord.com/api/webhooks/1/abc",
			"https://discord.com/api/webhooks/", "https://discord.com/api/webhooks/****abcd",
			"https://discord.com.evil.com/api/webhooks/1/abc" })
	void invalidWebhookIsRejectedAndNotEchoed(String webhook) throws Exception {
		create("""
				{"name":"t","type":"PING","target":"8.8.8.8","intervalSeconds":60,"discordWebhookUrl":"%s"}"""
			.formatted(webhook)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("discordWebhookUrl"))
			.andExpect(content -> {
				// 형식 안내 메시지에 접두사(https://discord.com/api/webhooks/)는 나올 수 있으므로 id/토큰 부분이 없는지 본다
				String secret = webhook.substring(webhook.indexOf("/webhooks/") + "/webhooks/".length());
				if (!secret.isEmpty()) {
					assertThat(content.getResponse().getContentAsString()).doesNotContain(secret);
				}
			});
	}

	@Test
	void discordappDomainIsAccepted() throws Exception {
		create("""
				{"name":"t","type":"PING","target":"8.8.8.8","intervalSeconds":60,
				 "discordWebhookUrl":"https://discordapp.com/api/webhooks/1/abcDEF"}""")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.discordWebhookMasked").value("https://discordapp.com/api/webhooks/****cDEF"));
	}

	@Test
	void listDoesNotExposeWebhook() throws Exception {
		create("""
				{"name":"t","type":"PING","target":"8.8.8.8","intervalSeconds":60,"discordWebhookUrl":"%s"}"""
			.formatted(WEBHOOK)).andExpect(status().isCreated());
		this.mvc.perform(get("/api/monitors"))
			.andExpect(status().isOk())
			.andExpect(content -> assertThat(content.getResponse().getContentAsString()).doesNotContain(WEBHOOK_TOKEN));
	}

	@ParameterizedTest
	@CsvSource({ "https://discord.com/api/webhooks/123/abcDEF?thread_id=456, https://discord.com/api/webhooks/****cDEF?thread_id=456",
			"https://discordapp.com/api/webhooks/1/tok_en-9?thread_id=1, https://discordapp.com/api/webhooks/****en-9?thread_id=1" })
	void webhookWithThreadIdIsAccepted(String webhook, String masked) throws Exception {
		create("""
				{"name":"t","type":"PING","target":"8.8.8.8","intervalSeconds":60,"discordWebhookUrl":"%s"}"""
			.formatted(webhook)).andExpect(status().isCreated())
			.andExpect(jsonPath("$.discordWebhookMasked").value(masked));
	}

	@ParameterizedTest
	@CsvSource({ "https://discord.com/api/webhooks/123/abc?foo=1", "https://discord.com/api/webhooks/123/abc?thread_id=abc",
			"https://discord.com/api/webhooks/123/abc?thread_id=", "https://discord.com/api/webhooks/123/abc?thread_id=1&foo=2",
			"https://discord.com/api/webhooks/****cDEF?thread_id=456" })
	void webhookWithOtherQueryIsRejected(String webhook) throws Exception {
		create("""
				{"name":"t","type":"PING","target":"8.8.8.8","intervalSeconds":60,"discordWebhookUrl":"%s"}"""
			.formatted(webhook)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.fieldErrors[0].field").value("discordWebhookUrl"));
	}

	// ---------- 스프링 기본 오류도 공통 형식 ----------

	@Test
	void methodNotAllowedUsesCommonErrorFormat() throws Exception {
		this.mvc.perform(delete("/api/monitors"))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(header().exists("Allow"))
			.andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
			.andExpect(jsonPath("$.message").value("지원하지 않는 HTTP 메서드입니다."))
			.andExpect(jsonPath("$.fieldErrors", hasSize(0)));
	}

	@Test
	void unsupportedMediaTypeUsesCommonErrorFormat() throws Exception {
		this.mvc.perform(post("/api/monitors").contentType(MediaType.TEXT_PLAIN).content("hello"))
			.andExpect(status().isUnsupportedMediaType())
			.andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
	}

	@Test
	void unknownPathUsesCommonErrorFormat() throws Exception {
		this.mvc.perform(get("/api/no-such-path"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"))
			.andExpect(jsonPath("$.message").value("요청한 주소를 찾을 수 없습니다."));
	}

	// ---------- 404 ----------

	@Test
	void unknownIdReturns404() throws Exception {
		String valid = monitorJson("PING", "8.8.8.8", 60);
		for (ResultActions result : new ResultActions[] { this.mvc.perform(get("/api/monitors/999999")),
				this.mvc.perform(put("/api/monitors/999999").contentType(MediaType.APPLICATION_JSON).content(valid)),
				this.mvc.perform(delete("/api/monitors/999999")), this.mvc.perform(patch("/api/monitors/999999/pause")),
				this.mvc.perform(patch("/api/monitors/999999/resume")) }) {
			result.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("MONITOR_NOT_FOUND"))
				.andExpect(jsonPath("$.message", not(nullValue())));
		}
		this.mvc.perform(get("/api/monitors/abc"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"))
			.andExpect(jsonPath("$.fieldErrors[0].field").value("id"));
	}

	// ---------- Swagger ----------

	@Test
	void openApiDocsListMonitorApis() throws Exception {
		this.mvc.perform(get("/v3/api-docs"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.info.title").value("Bocho API"))
			.andExpect(jsonPath("$.paths['/api/monitors'].post").exists())
			.andExpect(jsonPath("$.paths['/api/monitors'].get").exists())
			.andExpect(jsonPath("$.paths['/api/monitors/{id}'].get").exists())
			.andExpect(jsonPath("$.paths['/api/monitors/{id}'].put").exists())
			.andExpect(jsonPath("$.paths['/api/monitors/{id}'].delete").exists())
			.andExpect(jsonPath("$.paths['/api/monitors/{id}/pause'].patch").exists())
			.andExpect(jsonPath("$.paths['/api/monitors/{id}/resume'].patch").exists());
	}

	// ---------- helpers ----------

	private ResultActions create(String json) throws Exception {
		return this.mvc.perform(post("/api/monitors").contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private static String monitorJson(String type, String target, int intervalSeconds) {
		return """
				{"name":"test","type":"%s","target":"%s","intervalSeconds":%d}""".formatted(type, target,
				intervalSeconds);
	}

	private String webhookInDb(long id) {
		return this.jdbcTemplate.queryForObject("SELECT discord_webhook_url FROM monitor WHERE id = ?", String.class,
				id);
	}

}
