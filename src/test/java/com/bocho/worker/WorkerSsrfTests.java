package com.bocho.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.bocho.TestcontainersConfiguration;
import com.bocho.check.message.CheckRequestMessage;
import com.bocho.check.message.CheckResultMessage;
import com.bocho.check.message.FailureReason;
import com.bocho.common.net.HostResolver;
import com.bocho.monitor.MonitorType;

/**
 * SSRF 차단 (운영 기본값: 내부 주소 허용 꺼짐).
 * 가짜 DNS: internal.bocho.test → 127.0.0.1 (테스트 서버가 있는 주소 = 접속하면 들킨다),
 * mixed.bocho.test → 공개 IP + 10.0.0.5 (하나라도 내부면 막는다).
 */
@SpringBootTest(properties = { "bocho.scheduler.enabled=false", "bocho.worker.enabled=true",
		"bocho.security.allow-private-targets=false" })
@Import({ TestcontainersConfiguration.class, WorkerSsrfTests.FakeDns.class })
class WorkerSsrfTests extends WorkerTestSupport {

	@TestConfiguration(proxyBeanMethods = false)
	static class FakeDns {

		@Bean
		@Primary
		HostResolver fakeHostResolver() {
			return new HostResolver() {
				@Override
				public List<InetAddress> resolve(String host) throws UnknownHostException {
					return switch (host) {
						case "internal.bocho.test" -> List.of(InetAddress.getByName("127.0.0.1"));
						case "mixed.bocho.test" ->
							List.of(InetAddress.getByName("93.184.215.14"), InetAddress.getByName("10.0.0.5"));
						default -> super.resolve(host);
					};
				}
			};
		}

	}

	@Autowired
	WebApplicationContext context;

	@Test
	void internalTargetsAreBlockedWithoutConnecting() throws Exception {
		int port = server.port();
		List<CheckRequestMessage> requests = List.of(
				request(601, MonitorType.HTTP, "http://127.0.0.1:" + port + "/ok", 5),
				request(602, MonitorType.HTTP, "http://localhost:" + port + "/ok", 5),
				request(603, MonitorType.HTTP, "http://internal.bocho.test:" + port + "/ok", 5),
				request(604, MonitorType.HTTP, "http://169.254.169.254/latest/meta-data/", 5),
				request(605, MonitorType.HTTP, "http://[::1]:" + port + "/ok", 5),
				request(606, MonitorType.TCP, "10.0.0.1:22", 5),
				request(607, MonitorType.TCP, "mixed.bocho.test:" + port, 5),
				request(608, MonitorType.TCP, "internal.bocho.test:" + port, 5),
				request(609, MonitorType.PING, "127.0.0.1", 5),
				request(610, MonitorType.PING, "192.168.0.1", 5));
		for (CheckRequestMessage request : requests) {
			send(request);
		}
		for (CheckRequestMessage request : requests) {
			CheckResultMessage result = awaitResult(request, Duration.ofSeconds(20));
			assertThat(result.success()).as(request.target()).isFalse();
			assertThat(result.failureReason()).as(request.target()).isEqualTo(FailureReason.BLOCKED_ADDRESS);
			assertThat(result.responseTimeMs()).as(request.target()).isLessThan(1000); // 접속 시도·대기 없음
		}
		assertThat(server.totalHits()).isZero(); // 테스트 서버(127.0.0.1)에 요청이 한 번도 오지 않음
	}

	// ---------- 등록 API ----------

	@ParameterizedTest
	@CsvSource({ "HTTP, http://127.0.0.1:8080", "HTTP, http://localhost:8080/health", "HTTP, http://[fd00::1]/",
			"HTTP, http://169.254.169.254/latest/meta-data/", "TCP, 10.0.0.1:5432", "TCP, localhost:6379",
			"TCP, '[::1]:80'", "PING, 192.168.0.1", "PING, 127.0.0.1" })
	void registeringInternalAddressIs400(String type, String target) throws Exception {
		mvc().perform(post("/api/monitors").contentType(MediaType.APPLICATION_JSON).content(json(type, target)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"))
			.andExpect(jsonPath("$.fieldErrors[*].field", hasItem("target")));
	}

	@ParameterizedTest
	@CsvSource({ "PING, 8.8.8.8", "HTTP, https://example.com/health", "HTTP, https://internal.bocho.test/",
			"TCP, db.example.com:5432" })
	void publicIpAndDomainsCanBeRegistered(String type, String target) throws Exception {
		// 도메인은 등록할 때 DNS를 조회하지 않는다 (internal.bocho.test도 통과 → 확인 시점에 막힘)
		mvc().perform(post("/api/monitors").contentType(MediaType.APPLICATION_JSON).content(json(type, target)))
			.andExpect(status().isCreated());
	}

	private MockMvc mvc() {
		return MockMvcBuilders.webAppContextSetup(this.context).build();
	}

	private static String json(String type, String target) {
		return """
				{"name":"t","type":"%s","target":"%s","intervalSeconds":60}""".formatted(type, target);
	}

}
