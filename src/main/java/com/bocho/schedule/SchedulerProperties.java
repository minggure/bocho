package com.bocho.schedule;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 스케줄러 설정 ({@code bocho.scheduler.*}).
 *
 * @param enabled 자동 실행 여부. false면 1초 주기 실행만 끄고, 직접 {@link CheckScheduler#runOnce()}를 부를 수 있다
 * @param intervalMs 실행 간격(밀리초). 이전 실행이 끝난 뒤부터 잰다(fixedDelay)
 * @param batchSize 한 번에 꺼낼 최대 모니터 수
 * @param lockTtl 분산 락 만료 시간. 앱이 락을 쥔 채 죽어도 이 시간이 지나면 풀린다
 * @param sendTimeout 발행 결과(Kafka 응답)를 기다리는 최대 시간
 */
@ConfigurationProperties("bocho.scheduler")
public record SchedulerProperties(
		@DefaultValue("true") boolean enabled,
		@DefaultValue("1000") long intervalMs,
		@DefaultValue("500") int batchSize,
		@DefaultValue("30s") Duration lockTtl,
		@DefaultValue("15s") Duration sendTimeout) {

}
