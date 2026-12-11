package com.bocho.query;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.bocho.connectivity.ConnectivityChangedEvent;
import com.bocho.monitor.MonitorChangedEvent;

/**
 * 모니터가 바뀌면(등록·수정·삭제·정지·재개, 상태 UP↔DOWN) 대시보드 캐시를 지운다 = "바뀌면 지우기"(캐시 무효화).
 * <p>
 * {@code AFTER_COMMIT}: DB에 확정된 <b>뒤에</b> 지운다. 커밋 전에 지우면 그 사이 다른 요청이 옛 값을 다시 캐시에 넣을 수 있다.
 * Redis는 앱들이 함께 쓰므로, 상태를 바꾼 앱이 지우면 다른 앱의 대시보드도 곧바로 새 값을 계산한다.
 */
@Component
class DashboardCacheInvalidator {

	private final DashboardCache cache;

	DashboardCacheInvalidator(DashboardCache cache) {
		this.cache = cache;
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void on(MonitorChangedEvent event) {
		this.cache.evict();
	}

	/** 끊김 감지 상태(OK ↔ LOST)가 바뀌면 대시보드 맨 위 띠가 바로 바뀌도록 */
	@EventListener
	void on(ConnectivityChangedEvent event) {
		this.cache.evict();
	}

}
