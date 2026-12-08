package com.bocho.schedule;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * {@link CheckScheduler}를 1초(bocho.scheduler.interval-ms)마다 실행한다.
 * fixedDelay = 이전 실행이 끝난 뒤부터 간격을 잰다 → 한 인스턴스 안에서 실행이 겹치지 않는다.
 * {@code bocho.scheduler.enabled=false}면 이 빈이 만들어지지 않는다 (테스트에서 직접 실행할 때).
 */
@Component
@ConditionalOnProperty(name = "bocho.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class CheckSchedulerTrigger {

	private final CheckScheduler checkScheduler;

	public CheckSchedulerTrigger(CheckScheduler checkScheduler) {
		this.checkScheduler = checkScheduler;
	}

	@Scheduled(fixedDelayString = "${bocho.scheduler.interval-ms:1000}",
			initialDelayString = "${bocho.scheduler.interval-ms:1000}")
	void tick() {
		this.checkScheduler.runOnce();
	}

}
