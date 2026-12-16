package com.bocho.worker;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import com.bocho.common.net.CheckTarget;
import com.bocho.common.net.HostResolver;
import com.bocho.monitor.MonitorType;

/**
 * 끊김 감지용 기준 대상 확인 (TCP·PING). 모니터 확인과 같은 {@link TcpChecker}·{@link PingChecker}를 쓰되 두 가지가 다르다:
 * <ul>
 * <li><b>내부 주소 차단(SSRF 검사)을 하지 않는다</b> — 기준 대상은 관리자가 설정 파일에 넣는 값이라 공유기·게이트웨이 같은 내부 주소도 받아야 한다.
 * 화면·API로 등록하는 모니터는 지금처럼 {@link CheckRunner}가 막는다</li>
 * <li>Kafka를 거치지 않고 부른 쪽에서 바로 성공·실패만 받는다</li>
 * </ul>
 */
@Component
public class ReferenceProbe implements DisposableBean {

	private final Map<MonitorType, Checker> checkers;

	private final HostResolver hostResolver;

	private final ExecutorService executor = Executors
		.newThreadPerTaskExecutor(Thread.ofVirtual().name("bocho-reference-", 0).factory());

	ReferenceProbe(TcpChecker tcp, PingChecker ping, HostResolver hostResolver) {
		this.checkers = Map.of(MonitorType.TCP, tcp, MonitorType.PING, ping);
		this.hostResolver = hostResolver;
	}

	/**
	 * 기준 대상 하나의 확인을 시작한다(가상 스레드). 결과는 성공이면 true, 실패·오류면 false.
	 * 확인은 timeout 안에 끝나도록 만들어져 있지만 DNS 조회가 늦을 수 있으므로, 부른 쪽도 기다리는 시간을 정해 두고 넘으면 실패로 본다.
	 */
	public Future<Boolean> probe(MonitorType type, CheckTarget target, Duration timeout) {
		return this.executor.submit(() -> {
			long deadline = System.nanoTime() + timeout.toNanos();
			try {
				List<InetAddress> addresses = this.hostResolver.resolve(target.host());
				Duration remaining = Duration.ofNanos(Math.max(1_000_000L, deadline - System.nanoTime()));
				return this.checkers.get(type).check(null, target, addresses, remaining).success();
			}
			catch (Exception ex) {
				return false;
			}
		});
	}

	@Override
	public void destroy() {
		this.executor.shutdownNow();
	}

}
