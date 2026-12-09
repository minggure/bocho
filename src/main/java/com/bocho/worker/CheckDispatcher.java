package com.bocho.worker;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.check.message.CheckResultMessage;

/**
 * 지시서를 가상 스레드에 나눠 준다 (순찰병 배치).
 * <ul>
 * <li><b>가상 스레드</b>: 확인 1건 = 가상 스레드 1개. 네트워크 응답을 기다리는 동안 OS 스레드를 놓아주므로 수백 건을 동시에
 * 기다려도 가볍다. 느린 대상 하나가 다른 확인을 막지 않는다</li>
 * <li><b>상한</b>: 동시에 진행 중인 확인은 maxInFlight(기본 200)까지. 꽉 차면 리스너가 자리가 날 때까지 기다린다
 * → Kafka에서 더 꺼내 오지 않는다 (자연스러운 속도 조절)</li>
 * <li><b>같은 모니터는 순서대로</b>: monitorId별로 앞 확인이 끝난 뒤에 다음 확인을 시작한다(꼬리 잇기).
 * 다른 모니터끼리는 기다리지 않는다</li>
 * </ul>
 */
@Component
class CheckDispatcher implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(CheckDispatcher.class);

	private final CheckRunner runner;

	private final CheckResultPublisher publisher;

	private final WorkerStats stats;

	private final Semaphore permits;

	/** monitorId → 그 모니터의 마지막 확인 작업. 끝나면 지운다 */
	private final ConcurrentHashMap<Long, CompletableFuture<Void>> tails = new ConcurrentHashMap<>();

	private final ExecutorService executor = Executors
		.newThreadPerTaskExecutor(Thread.ofVirtual().name("bocho-check-", 0).factory());

	CheckDispatcher(CheckRunner runner, CheckResultPublisher publisher, WorkerStats stats, WorkerProperties properties) {
		this.runner = runner;
		this.publisher = publisher;
		this.stats = stats;
		this.permits = new Semaphore(Math.max(1, properties.maxInFlight()));
	}

	/**
	 * 확인을 맡기고 바로 돌아온다. 진행 중인 확인이 상한이면 자리가 날 때까지 기다린다.
	 */
	void submit(CheckRequestMessage request) throws InterruptedException {
		this.permits.acquire();
		this.stats.inFlight().incrementAndGet();
		Long monitorId = request.monitorId();
		CompletableFuture<Void> task = this.tails.compute(monitorId, (id, previous) -> {
			CompletableFuture<Void> after = (previous == null) ? CompletableFuture.completedFuture(null)
					: previous.exceptionally(ex -> null);
			return after.thenRunAsync(() -> process(request), this.executor);
		});
		task.whenComplete((ignored, ex) -> {
			this.tails.remove(monitorId, task); // 그 사이 다음 작업이 이어 붙었으면 남겨 둔다
			this.stats.inFlight().decrementAndGet();
			this.permits.release();
		});
	}

	private void process(CheckRequestMessage request) {
		try {
			CheckResultMessage result = this.runner.run(request);
			this.stats.recordResult(result);
			log.debug("확인 완료 monitorId={} {} {} {}ms {}", result.monitorId(), result.type(),
					result.success() ? "UP" : "DOWN", result.responseTimeMs(),
					(result.failureReason() != null) ? result.failureReason() : "");
			if (!this.publisher.publish(result)) {
				this.stats.recordPublishFailure();
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt(); // 종료 중: 결과를 내지 않는다
		}
		catch (RuntimeException ex) {
			log.warn("확인 처리 중 예기치 않은 오류 (monitorId={}, requestId={}): {}", request.monitorId(),
					request.requestId(), Failures.describe(ex));
		}
	}

	/** 앱 종료: 리스너가 먼저 멈춘 뒤 불린다. 진행 중인 확인을 최대 10초 기다린다 */
	@Override
	public void destroy() throws InterruptedException {
		this.executor.shutdown();
		if (!this.executor.awaitTermination(10, TimeUnit.SECONDS)) {
			this.executor.shutdownNow();
		}
	}

}
