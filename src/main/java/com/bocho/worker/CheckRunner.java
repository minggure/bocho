package com.bocho.worker;

import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.check.message.CheckResultMessage;
import com.bocho.check.message.FailureReason;
import com.bocho.common.net.CheckTarget;
import com.bocho.common.net.HostResolver;
import com.bocho.common.net.TargetAddressPolicy;
import com.bocho.monitor.MonitorType;

/**
 * 지시서 한 장을 확인해서 결과 메시지를 만든다.
 * <ol>
 * <li>대상에서 호스트를 꺼내 DNS로 IP 목록을 얻는다 (IP 리터럴이면 조회 없음)</li>
 * <li>IP가 하나라도 내부 주소면 접속하지 않고 {@link FailureReason#BLOCKED_ADDRESS}</li>
 * <li>방식별 {@link Checker}가 그 IP로만 접속해 확인</li>
 * </ol>
 * DNS 조회까지 포함한 전체가 timeoutSeconds 안에 끝나야 한다. 넘으면 기다리지 않고 TIMEOUT으로 끝낸다.
 */
@Component
class CheckRunner implements DisposableBean {

	private final Map<MonitorType, Checker> checkers = new EnumMap<>(MonitorType.class);

	private final HostResolver hostResolver;

	private final TargetAddressPolicy addressPolicy;

	private final Clock clock;

	/** 시간 제한을 걸기 위해 실제 확인은 별도 가상 스레드에서 돌리고, 부른 쪽은 제한 시간만큼만 기다린다 */
	private final ExecutorService executor = Executors
		.newThreadPerTaskExecutor(Thread.ofVirtual().name("bocho-check-io-", 0).factory());

	CheckRunner(List<Checker> checkers, HostResolver hostResolver, TargetAddressPolicy addressPolicy, Clock clock) {
		checkers.forEach(checker -> this.checkers.put(checker.type(), checker));
		this.hostResolver = hostResolver;
		this.addressPolicy = addressPolicy;
		this.clock = clock;
	}

	/**
	 * @throws InterruptedException 워커가 종료되는 중 → 결과를 만들지 않는다 (거짓 DOWN 방지)
	 */
	CheckResultMessage run(CheckRequestMessage request) throws InterruptedException {
		long startedAt = System.nanoTime();
		CheckOutcome outcome = runWithTimeout(request);
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
		// JSON을 읽을 때 시각이 UTC로 바뀌므로, 지시서와 같은 표기(+09:00)가 되도록 앱 시간대로 되돌린다 (같은 순간)
		OffsetDateTime scheduledAt = request.scheduledAt().atZoneSameInstant(this.clock.getZone()).toOffsetDateTime();
		return new CheckResultMessage(request.requestId(), request.monitorId(), request.type(), outcome.success(),
				outcome.statusCode(), elapsedMs, outcome.failureReason(), outcome.errorMessage(), scheduledAt,
				OffsetDateTime.now(this.clock));
	}

	private CheckOutcome runWithTimeout(CheckRequestMessage request) throws InterruptedException {
		Duration timeout = Duration.ofSeconds(Math.max(1, request.timeoutSeconds()));
		long deadline = System.nanoTime() + timeout.toNanos();
		Future<CheckOutcome> future = this.executor.submit(() -> resolveAndCheck(request, deadline));
		try {
			return future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException ex) {
			future.cancel(true); // 가상 스레드의 소켓 대기는 인터럽트로 풀린다
			return CheckOutcome.down(FailureReason.TIMEOUT, null, timeout.toSeconds() + "초 안에 끝나지 않음");
		}
		catch (ExecutionException ex) {
			return Failures.classify(ex.getCause());
		}
		catch (InterruptedException ex) {
			future.cancel(true);
			throw ex;
		}
	}

	private CheckOutcome resolveAndCheck(CheckRequestMessage request, long deadline) throws Exception {
		CheckTarget target;
		try {
			target = CheckTarget.parse(request.type(), request.target());
		}
		catch (RuntimeException ex) {
			return CheckOutcome.down(FailureReason.UNKNOWN, null, "대상 형식 오류: " + ex.getMessage());
		}
		List<InetAddress> addresses = this.hostResolver.resolve(target.host());
		for (InetAddress address : addresses) {
			if (this.addressPolicy.isBlocked(address)) {
				return CheckOutcome.down(FailureReason.BLOCKED_ADDRESS, null,
						"내부 주소(" + address.getHostAddress() + ")라 접속하지 않음");
			}
		}
		Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
		if (remaining.isNegative() || remaining.isZero()) {
			throw new SocketTimeoutException("DNS 조회에 제한 시간을 모두 씀");
		}
		return this.checkers.get(request.type()).check(request, target, addresses, remaining);
	}

	@Override
	public void destroy() {
		this.executor.shutdownNow();
	}

}
