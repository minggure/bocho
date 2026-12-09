package com.bocho.worker;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.check.message.FailureReason;
import com.bocho.common.net.CheckTarget;
import com.bocho.monitor.MonitorType;

/**
 * PING 확인: OS의 {@code ping} 명령을 1번 보낸다 (자바는 권한 없이 ICMP를 직접 보낼 수 없다).
 * <ul>
 * <li>Windows: {@code ping -n 1 -w <ms> <IP>} / Linux 등: {@code ping -c 1 -W <초> <IP>}</li>
 * <li>검사를 통과한 IP를 인자로 넘긴다 → ping이 다시 DNS를 풀지 않는다. 셸을 거치지 않아 명령 주입도 없다</li>
 * <li>UP 조건: 종료 코드 0 <b>그리고</b> 출력에 실제 응답 표시(TTL= / time= / 시간=)가 있음.
 * Windows는 "대상 호스트에 연결할 수 없습니다" 응답에도 0으로 끝나는 경우가 있어서 출력까지 본다</li>
 * <li>ping 명령이 없거나 권한이 없으면 UP이 아니라 {@link FailureReason#PING_UNAVAILABLE} (거짓 UP 금지)</li>
 * </ul>
 * 자바 {@code InetAddress.isReachable}은 권한이 없으면 TCP 7번 포트 접속으로 대신하는데, 거부 응답(RST)도 "도달"로
 * 보기 때문에 쓰지 않는다.
 */
@Component
class PingChecker implements Checker {

	private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

	/** Windows 콘솔 출력은 시스템 기본 인코딩(한국어 Windows = MS949) */
	private static final Charset OUTPUT_CHARSET = Charset.forName(System.getProperty("native.encoding",
			Charset.defaultCharset().name()));

	private static final List<String> REPLY_MARKERS = List.of("ttl=", "time=", "time<", "시간=", "시간<");

	private static final List<String> NO_PERMISSION_MARKERS = List.of("operation not permitted", "permission denied",
			"not permitted");

	@Override
	public MonitorType type() {
		return MonitorType.PING;
	}

	@Override
	public CheckOutcome check(CheckRequestMessage request, CheckTarget target, List<InetAddress> addresses,
			Duration timeout) throws Exception {
		InetAddress address = addresses.get(0);
		long timeoutMs = Math.max(1, timeout.toMillis());
		Process process;
		try {
			process = new ProcessBuilder(command(address, timeoutMs)).redirectErrorStream(true).start();
		}
		catch (IOException ex) {
			return CheckOutcome.down(FailureReason.PING_UNAVAILABLE, null, "ping 명령을 실행할 수 없습니다: " + ex.getMessage());
		}
		try {
			if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
				return CheckOutcome.down(FailureReason.TIMEOUT, null, "ping 응답 없음 (" + timeoutMs + "ms)");
			}
			// ping 출력은 몇 줄이라 파이프 버퍼에 다 들어간다 → 끝난 뒤에 읽어도 막히지 않는다
			String output = new String(process.getInputStream().readAllBytes(), OUTPUT_CHARSET)
				.toLowerCase(Locale.ROOT);
			return judge(process.exitValue(), output);
		}
		finally {
			process.destroyForcibly();
		}
	}

	static List<String> command(InetAddress address, long timeoutMs) {
		String ip = address.getHostAddress();
		if (WINDOWS) {
			return List.of("ping", (address instanceof Inet6Address) ? "-6" : "-4", "-n", "1", "-w",
					Long.toString(timeoutMs), ip);
		}
		long seconds = Math.max(1, (timeoutMs + 999) / 1000);
		return List.of("ping", "-c", "1", "-W", Long.toString(seconds), ip);
	}

	static CheckOutcome judge(int exitCode, String lowerCaseOutput) {
		if (NO_PERMISSION_MARKERS.stream().anyMatch(lowerCaseOutput::contains)) {
			return CheckOutcome.down(FailureReason.PING_UNAVAILABLE, null, "ping 권한 없음: " + summaryLine(lowerCaseOutput));
		}
		boolean replied = REPLY_MARKERS.stream().anyMatch(lowerCaseOutput::contains);
		if (exitCode == 0 && replied) {
			return CheckOutcome.up(null);
		}
		if (exitCode == 0) {
			return CheckOutcome.down(FailureReason.CONNECTION_FAILED, null, "응답 대신 오류 응답을 받음: " + summaryLine(lowerCaseOutput));
		}
		return CheckOutcome.down(FailureReason.TIMEOUT, null, "ping 응답 없음 (종료 코드 " + exitCode + ")");
	}

	private static String summaryLine(String output) {
		String[] lines = output.strip().split("\\R");
		for (String line : lines) {
			if (line.contains("unreachable") || line.contains("연결할 수 없") || line.contains("not permitted")
					|| line.contains("denied")) {
				return line.strip();
			}
		}
		return lines[lines.length - 1].strip();
	}

}
