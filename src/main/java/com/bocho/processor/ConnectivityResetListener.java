package com.bocho.processor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.bocho.connectivity.ConnectivityChangedEvent;

/**
 * 내 쪽 끊김이 시작(LOST)되거나 끝날(OK) 때 <b>모든 모니터의 연속 실패 수를 0으로</b> 한다.
 * <ul>
 * <li>시작 때: 끊김을 알아채기 전(약 20초)에 쌓인 실패 1~2회가 남아 있으면, 복귀 뒤 실패 1번만으로 DOWN이 될 수 있다</li>
 * <li>끝날 때: 끊긴 동안 세지 않은 상태에서 다시 처음부터 센다 → 복귀 뒤 3회 연속 실패해야 DOWN</li>
 * </ul>
 */
@Component
class ConnectivityResetListener {

	private static final Logger log = LoggerFactory.getLogger(ConnectivityResetListener.class);

	private final FailureCounter counter;

	ConnectivityResetListener(FailureCounter counter) {
		this.counter = counter;
	}

	@EventListener
	void on(ConnectivityChangedEvent event) {
		try {
			long deleted = this.counter.resetAll();
			log.info("끊김 상태 {} → 모든 모니터의 연속 실패 수 초기화 ({}개)", event.snapshot().status(), deleted);
		}
		catch (RuntimeException ex) {
			log.warn("연속 실패 수 초기화 실패 (Redis): {}", ex.toString());
		}
	}

}
