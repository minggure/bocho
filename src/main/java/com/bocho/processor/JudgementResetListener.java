package com.bocho.processor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.bocho.monitor.MonitorJudgementResetEvent;

/**
 * 정지·재개·삭제·대상 변경이 DB에 커밋된 뒤 Redis 연속 실패 횟수를 지운다 (처음부터 다시 셈).
 */
@Component
class JudgementResetListener {

	private static final Logger log = LoggerFactory.getLogger(JudgementResetListener.class);

	private final FailureCounter counter;

	JudgementResetListener(FailureCounter counter) {
		this.counter = counter;
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	void on(MonitorJudgementResetEvent event) {
		try {
			this.counter.reset(event.monitorId());
		}
		catch (RuntimeException ex) {
			// DB는 이미 커밋됨. 횟수가 남아 있어도 다음 성공 1번이면 0이 된다
			log.warn("연속 실패 횟수 초기화 실패 (monitorId={}): {}", event.monitorId(), ex.toString());
		}
	}

}
