package com.bocho.schedule;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * {@link CheckScheduler}를 1초(bocho.scheduler.interval-ms)마다 실행한다.
 * fixedDelay = 이전 실행이 끝난 뒤부터 간격을 잰다 → 한 인스턴스 안에서 실행이 겹치지 않는다.
 * {@code bocho.scheduler.enabled=false}면 이 빈이 만들어지지 않는다 (테스트에서 직접 실행할 때).
 * <p>
 * Redis가 멈추면 잠금·스케줄 읽기가 2초(spring.data.redis.timeout) 뒤 예외로 끝난다. 그대로 두면 스프링이 차례마다
 * 스택 트레이스가 붙은 ERROR를 찍으므로(약 3초마다), 여기서 받아 <b>처음 한 번과 1분마다 WARN 한 줄</b>, 돌아오면 INFO 한 줄로 줄인다.
 */
@Component
@ConditionalOnProperty(name = "bocho.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class CheckSchedulerTrigger {

	private static final Logger log = LoggerFactory.getLogger(CheckSchedulerTrigger.class);

	private static final long WARN_EVERY_NANOS = 60_000_000_000L;

	private final CheckScheduler checkScheduler;

	/** 실패가 이어진 횟수와 마지막 WARN 시각 (이 작업은 겹쳐 돌지 않으므로 한 스레드만 바꾼다) */
	private long failures;

	private long lastWarnNanos;

	public CheckSchedulerTrigger(CheckScheduler checkScheduler) {
		this.checkScheduler = checkScheduler;
	}

	@Scheduled(fixedDelayString = "${bocho.scheduler.interval-ms:1000}",
			initialDelayString = "${bocho.scheduler.interval-ms:1000}")
	void tick() {
		try {
			this.checkScheduler.runOnce();
			if (this.failures > 0) {
				log.info("스케줄러 다시 동작 (실패 {}번 뒤 회복)", this.failures);
				this.failures = 0;
			}
		}
		catch (RuntimeException ex) {
			long now = System.nanoTime();
			if (this.failures == 0 || now - this.lastWarnNanos >= WARN_EVERY_NANOS) {
				this.lastWarnNanos = now;
				log.warn("스케줄러 차례 실패 (Redis·DB 확인 필요, 다음 차례에 다시, 이 경고는 1분에 한 번): {}", ex.toString());
			}
			this.failures++;
		}
	}

}
