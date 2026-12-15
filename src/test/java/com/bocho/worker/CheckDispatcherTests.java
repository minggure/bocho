package com.bocho.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.check.message.CheckResultMessage;
import com.bocho.monitor.MonitorType;

/**
 * 가상 스레드 배치 규칙: 같은 모니터는 차례대로, 다른 모니터는 동시에.
 */
class CheckDispatcherTests {

	final List<String> events = new CopyOnWriteArrayList<>();

	final CheckRunner runner = mock(CheckRunner.class);

	final CheckResultPublisher publisher = mock(CheckResultPublisher.class);

	CheckDispatcher dispatcher;

	@AfterEach
	void tearDown() throws Exception {
		this.dispatcher.destroy();
	}

	@Test
	void sameMonitorRunsInOrderOtherMonitorsRunConcurrently() throws Exception {
		when(this.runner.run(any())).thenAnswer(invocation -> {
			CheckRequestMessage request = invocation.getArgument(0);
			this.events.add("start:" + request.requestId());
			Thread.sleep(300);
			this.events.add("end:" + request.requestId());
			return result(request);
		});
		when(this.publisher.publish(any())).thenReturn(true);
		WorkerStats stats = new WorkerStats();
		this.dispatcher = new CheckDispatcher(this.runner, this.publisher, stats, properties(200));

		this.dispatcher.submit(request("A1", 1L));
		this.dispatcher.submit(request("A2", 1L));
		this.dispatcher.submit(request("B1", 2L));

		verify(this.publisher, timeout(5000).times(3)).publish(any());
		// 같은 모니터(1): A1이 끝난 뒤에 A2 시작
		assertThat(this.events.indexOf("end:A1")).isLessThan(this.events.indexOf("start:A2"));
		// 다른 모니터(2): A1이 끝나기 전에 B1이 이미 시작 (기다리지 않음)
		assertThat(this.events.indexOf("start:B1")).isLessThan(this.events.indexOf("end:A1"));
		Thread.sleep(100);
		assertThat(stats.inFlight().get()).isZero();
		// 셋 다 맡긴 직후에는 동시에 3개가 진행 중이었다 (부하 테스트의 "최대 동시" 값)
		assertThat(stats.peakInFlight()).isEqualTo(3);
	}

	@Test
	void maxInFlightMakesSubmitWait() throws Exception {
		when(this.runner.run(any())).thenAnswer(invocation -> {
			Thread.sleep(500);
			return result(invocation.getArgument(0));
		});
		when(this.publisher.publish(any())).thenReturn(true);
		this.dispatcher = new CheckDispatcher(this.runner, this.publisher, new WorkerStats(), properties(1));

		this.dispatcher.submit(request("X1", 1L));
		long startedAt = System.nanoTime();
		this.dispatcher.submit(request("Y1", 2L)); // 자리가 1개뿐 → X1이 끝날 때까지 기다림
		assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isGreaterThan(Duration.ofMillis(300));
		verify(this.publisher, timeout(5000).times(2)).publish(any());
	}

	private static WorkerProperties properties(int maxInFlight) {
		return new WorkerProperties(true, "test", 3, maxInFlight, Duration.ofSeconds(60), 10000, 1,
				Duration.ofSeconds(1));
	}

	private static CheckRequestMessage request(String requestId, long monitorId) {
		return new CheckRequestMessage(requestId, monitorId, MonitorType.HTTP, "https://example.com", 5, null, null,
				OffsetDateTime.now());
	}

	private static CheckResultMessage result(CheckRequestMessage request) {
		return new CheckResultMessage(request.requestId(), request.monitorId(), request.type(), true, 200, 1, null, null,
				request.scheduledAt(), OffsetDateTime.now());
	}

}
