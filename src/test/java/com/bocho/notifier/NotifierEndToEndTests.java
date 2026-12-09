package com.bocho.notifier;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.bocho.TestcontainersConfiguration;
import com.bocho.monitor.MonitorService;
import com.bocho.monitor.MonitorType;
import com.bocho.monitor.dto.MonitorRequest;
import com.bocho.schedule.CheckScheduler;
import com.bocho.schedule.MonitorScheduleStore;
import com.jayway.jsonpath.JsonPath;

/**
 * 끝까지: 등록(Webhook = 가짜 디스코드) → 스케줄러 → 워커(닫힌 포트) → 결과처리기(3번째에 DOWN) → 알림 → 가짜 디스코드에 1건.
 */
@SpringBootTest(properties = { "bocho.scheduler.enabled=false", "bocho.worker.enabled=true",
		"bocho.processor.enabled=true", "bocho.notifier.enabled=true" })
@Import(TestcontainersConfiguration.class)
class NotifierEndToEndTests {

	static final FakeDiscordServer DISCORD;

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
	CheckScheduler scheduler;

	@Autowired
	MonitorScheduleStore scheduleStore;

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void closedPortSendsOneDownAlert() throws Exception {
		int closedPort;
		try (ServerSocket socket = new ServerSocket(0)) {
			closedPort = socket.getLocalPort();
		}
		long id = this.monitorService
			.create(new MonitorRequest("배차 ERP", MonitorType.TCP, "127.0.0.1:" + closedPort, 30, 2, null, null,
					"https://discord.com/api/webhooks/123/e2eToken"))
			.id();
		for (int round = 1; round <= 3; round++) {
			if (round > 1) {
				this.scheduleStore.schedule(id, System.currentTimeMillis());
				Thread.sleep(5);
			}
			assertThat(this.scheduler.runOnce().published()).isEqualTo(1);
			awaitResults(id, round);
		}
		List<FakeDiscordServer.Received> got = DISCORD.await(1, Duration.ofSeconds(30));
		assertThat(got).hasSize(1);
		assertThat((String) JsonPath.read(got.get(0).body(), "$.embeds[0].title")).isEqualTo("🔴 [장애] 배차 ERP");
		assertThat(got.get(0).body()).contains("연결 거부 (포트 닫힘)");
		assertThat(got.get(0).uri()).isEqualTo("/api/webhooks/123/e2eToken");
		Thread.sleep(2000);
		assertThat(DISCORD.received()).hasSize(1); // 그 뒤 중복 없음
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

}
