package com.bocho.worker;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;

import org.junit.jupiter.api.Test;

import com.bocho.check.message.FailureReason;

/**
 * ping 출력 판정 (실제 ping은 WorkerTests에서). 거짓 UP이 나오지 않는지가 핵심.
 */
class PingCheckerTests {

	@Test
	void replyWithTtlIsUp() {
		assertThat(PingChecker.judge(0, "reply from 8.8.8.8: bytes=32 time=31ms ttl=117").success()).isTrue();
		assertThat(PingChecker.judge(0, "8.8.8.8의 응답: 바이트=32 시간=31ms ttl=117").success()).isTrue();
		assertThat(PingChecker.judge(0, "64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=31.2 ms").success()).isTrue();
	}

	@Test
	void windowsUnreachableReplyWithExitZeroIsNotUp() {
		CheckOutcome outcome = PingChecker.judge(0, "reply from 192.168.0.1: destination host unreachable.");
		assertThat(outcome.success()).isFalse();
		assertThat(outcome.failureReason()).isEqualTo(FailureReason.CONNECTION_FAILED);
	}

	@Test
	void noPermissionIsUnavailableNotUp() {
		CheckOutcome outcome = PingChecker.judge(2, "ping: socket: operation not permitted");
		assertThat(outcome.success()).isFalse();
		assertThat(outcome.failureReason()).isEqualTo(FailureReason.PING_UNAVAILABLE);
	}

	@Test
	void noReplyIsTimeout() {
		CheckOutcome outcome = PingChecker.judge(1, "request timed out.");
		assertThat(outcome.success()).isFalse();
		assertThat(outcome.failureReason()).isEqualTo(FailureReason.TIMEOUT);
	}

	@Test
	void commandUsesResolvedIpNotHostname() throws Exception {
		assertThat(PingChecker.command(InetAddress.getByName("8.8.8.8"), 3000)).last().isEqualTo("8.8.8.8");
	}

}
