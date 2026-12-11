package com.bocho.processor;

import java.util.concurrent.atomic.LongAdder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 결과처리기 집계. 10초마다 INFO 한 줄 (아무 일 없으면 안 찍음). 상태 변경만 건마다 INFO.
 */
@Component
class ProcessorStats {

	private static final Logger log = LoggerFactory.getLogger(ProcessorStats.class);

	private final LongAdder received = new LongAdder();

	private final LongAdder skippedMonitor = new LongAdder();

	private final LongAdder saved = new LongAdder();

	private final LongAdder duplicate = new LongAdder();

	private final LongAdder stale = new LongAdder();

	private final LongAdder pingUnavailable = new LongAdder();

	private final LongAdder malformed = new LongAdder();

	private final LongAdder connectivityHeld = new LongAdder();

	private final LongAdder statusChanges = new LongAdder();

	private final LongAdder published = new LongAdder();

	private final ObjectProvider<StatusEventRelay> relay;

	ProcessorStats(ObjectProvider<StatusEventRelay> relay) {
		this.relay = relay;
	}

	void recordReceived(int count, int skipped) {
		this.received.add(count);
		this.skippedMonitor.add(skipped);
	}

	void recordSaved(int inserted, int duplicates) {
		this.saved.add(inserted);
		this.duplicate.add(duplicates);
	}

	void recordStale() {
		this.stale.increment();
	}

	void recordPingUnavailable() {
		this.pingUnavailable.increment();
	}

	void recordConnectivityHeld() {
		this.connectivityHeld.increment();
	}

	void recordMalformed() {
		this.malformed.increment();
	}

	void recordStatusChange() {
		this.statusChanges.increment();
	}

	void recordPublished(int count) {
		this.published.add(count);
	}

	@Scheduled(fixedRateString = "${bocho.processor.stats-interval-ms:10000}",
			initialDelayString = "${bocho.processor.stats-interval-ms:10000}")
	void logSummary() {
		long r = this.received.sumThenReset();
		long skip = this.skippedMonitor.sumThenReset();
		long s = this.saved.sumThenReset();
		long dup = this.duplicate.sumThenReset();
		long st = this.stale.sumThenReset();
		long ping = this.pingUnavailable.sumThenReset();
		long held = this.connectivityHeld.sumThenReset();
		long bad = this.malformed.sumThenReset();
		long changes = this.statusChanges.sumThenReset();
		long pub = this.published.sumThenReset();
		if (r + bad + pub == 0) {
			return;
		}
		long pending;
		try {
			pending = this.relay.getObject().pending();
		}
		catch (RuntimeException ex) {
			pending = -1;
		}
		log.info("결과처리 집계: 결과 {}건 (저장 {}, 중복 {}, 삭제·정지 모니터 {}, 형식 오류 {}) | 판정 제외: 오래됨 {}, PING 불가 {}, 내 쪽 끊김 중 실패 {} | "
				+ "상태 변경 {} | 이벤트 발행 {} (대기 {})", r, s, dup, skip, bad, st, ping, held, changes, pub, pending);
	}

}
