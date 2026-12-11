package com.bocho.connectivity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.bocho.monitor.MonitorType;
import com.bocho.schedule.MutableClock;

/**
 * 끊김 감지 판정 규칙 (스프링 없이). 확인 결과는 {@link ConnectivityMonitor#record}로 직접 넣는다.
 */
@ExtendWith(OutputCaptureExtension.class)
class ConnectivityMonitorTests {

	final MutableClock clock = new MutableClock(Instant.parse("2026-12-11T00:00:00Z"), ZoneId.of("Asia/Seoul"));

	final List<ConnectivityChangedEvent> events = new ArrayList<>();

	ConnectivityMonitor monitor(String... targets) {
		return new ConnectivityMonitor(new ConnectivityProperties(List.of(targets), 10000, Duration.ofSeconds(3), 2), null,
				null, e -> this.events.add((ConnectivityChangedEvent) e), this.clock);
	}

	@Test
	void twoAllFailRoundsMakeLostAndOneSuccessMakesOk(CapturedOutput output) {
		ConnectivityMonitor m = monitor("1.1.1.1:443", "8.8.8.8:443");
		assertThat(m.current().status()).isEqualTo(ConnectivityStatus.OK);

		m.record(false);
		assertThat(m.current().status()).isEqualTo(ConnectivityStatus.OK);
		this.clock.advance(Duration.ofSeconds(10));
		m.record(false);
		assertThat(m.current().status()).isEqualTo(ConnectivityStatus.LOST);
		assertThat(m.current().since()).isEqualTo(Instant.parse("2026-12-11T00:00:00Z")); // 첫 실패부터
		assertThat(output).contains("내 쪽 네트워크 끊김(LOST) 감지").contains("09:00:00부터, 10초째");

		m.record(false); // 계속 LOST, 이벤트 추가 없음
		this.clock.advance(Duration.ofMinutes(3));
		m.record(true);
		assertThat(m.current().status()).isEqualTo(ConnectivityStatus.OK);
		assertThat(m.current().since()).isEqualTo(Instant.parse("2026-12-11T00:03:10Z"));
		assertThat(output).contains("내 쪽 네트워크 연결 복구(OK): 끊김 3분 10초 (09:00:00부터)");
		assertThat(this.events).extracting(e -> e.snapshot().status())
			.containsExactly(ConnectivityStatus.LOST, ConnectivityStatus.OK);
	}

	@Test
	void successBetweenFailuresRestartsStreak() {
		ConnectivityMonitor m = monitor("1.1.1.1:443");
		m.record(false);
		m.record(true);
		m.record(false);
		assertThat(m.current().status()).isEqualTo(ConnectivityStatus.OK);
		m.record(false);
		assertThat(m.current().status()).isEqualTo(ConnectivityStatus.LOST);
	}

	@Test
	void emptyTargetsMeanDisabledAndNothingChanges() {
		ConnectivityMonitor m = monitor(" ", "");
		assertThat(m.current().status()).isEqualTo(ConnectivityStatus.DISABLED);
		assertThat(m.current().since()).isNull();
		m.record(false);
		m.record(false);
		m.record(false);
		assertThat(m.current().status()).isEqualTo(ConnectivityStatus.DISABLED);
		assertThat(m.current().lost()).isFalse();
		assertThat(this.events).isEmpty();
	}

	@Test
	void parsesTcpAndPingTargets() {
		assertThat(ConnectivityMonitor.parse("1.1.1.1:443").type()).isEqualTo(MonitorType.TCP);
		assertThat(ConnectivityMonitor.parse("1.1.1.1:443").target().port()).isEqualTo(443);
		assertThat(ConnectivityMonitor.parse("[2606:4700:4700::1111]:443").type()).isEqualTo(MonitorType.TCP);
		assertThat(ConnectivityMonitor.parse("[2606:4700:4700::1111]:443").target().host())
			.isEqualTo("2606:4700:4700::1111");
		assertThat(ConnectivityMonitor.parse("192.168.0.1").type()).isEqualTo(MonitorType.PING);
		assertThat(ConnectivityMonitor.parse("gateway.local").type()).isEqualTo(MonitorType.PING);
		assertThat(ConnectivityMonitor.parse("2606:4700:4700::1111").type()).isEqualTo(MonitorType.PING);
		assertThatThrownBy(() -> ConnectivityMonitor.parse("1.1.1.1:99999"))
			.hasMessageContaining("reference-targets 형식 오류");
		assertThatThrownBy(() -> ConnectivityMonitor.parse("1.1.1.1:abc")).isInstanceOf(IllegalArgumentException.class);
	}

}
