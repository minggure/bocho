package com.bocho.worker;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckResultMessage;

/**
 * 워커 처리 건수 집계. 건마다 INFO를 찍으면 로그가 폭주하므로, 일정 주기(기본 10초)에 한 줄로 요약한다.
 * 그 사이에 아무 일도 없었으면 찍지 않는다. 건별 내용은 DEBUG.
 */
@Component
class WorkerStats {

	private static final Logger log = LoggerFactory.getLogger(WorkerStats.class);

	private final LongAdder up = new LongAdder();

	private final LongAdder down = new LongAdder();

	private final LongAdder totalMs = new LongAdder();

	private final LongAdder stale = new LongAdder();

	private final LongAdder malformed = new LongAdder();

	private final LongAdder publishFailed = new LongAdder();

	private final AtomicInteger inFlight = new AtomicInteger();

	/** 지난 집계 뒤 가장 많았던 동시 진행 수 (부하 테스트에서 "동시에 몇 개까지 돌았나"를 보려고) */
	private final AtomicInteger peakInFlight = new AtomicInteger();

	void recordResult(CheckResultMessage result) {
		(result.success() ? this.up : this.down).increment();
		this.totalMs.add(result.responseTimeMs());
	}

	void recordStale() {
		this.stale.increment();
	}

	void recordMalformed() {
		this.malformed.increment();
	}

	void recordPublishFailure() {
		this.publishFailed.increment();
	}

	AtomicInteger inFlight() {
		return this.inFlight;
	}

	/** 확인 하나를 시작할 때: 진행 중 수를 1 올리고 최댓값을 갱신 */
	void startCheck() {
		int now = this.inFlight.incrementAndGet();
		this.peakInFlight.accumulateAndGet(now, Math::max);
	}

	int peakInFlight() {
		return this.peakInFlight.get();
	}

	@Scheduled(fixedRateString = "${bocho.worker.stats-interval-ms:10000}",
			initialDelayString = "${bocho.worker.stats-interval-ms:10000}")
	void logSummary() {
		long ups = this.up.sumThenReset();
		long downs = this.down.sumThenReset();
		long ms = this.totalMs.sumThenReset();
		long stales = this.stale.sumThenReset();
		long malformeds = this.malformed.sumThenReset();
		long publishFails = this.publishFailed.sumThenReset();
		int running = this.inFlight.get();
		int peak = this.peakInFlight.getAndSet(running);
		long checks = ups + downs;
		if (checks == 0 && stales == 0 && malformeds == 0 && publishFails == 0 && running == 0) {
			return;
		}
		log.info("워커 집계: 확인 {}건 (UP {}, DOWN {}), 평균 {}ms | 건너뜀: 오래된 지시서 {}, 형식 오류 {} | 결과 발행 실패 {} | 진행 중 {} (최대 {})",
				checks, ups, downs, (checks == 0) ? 0 : ms / checks, stales, malformeds, publishFails, running, peak);
	}

}
