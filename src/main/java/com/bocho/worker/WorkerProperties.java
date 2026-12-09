package com.bocho.worker;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 워커 설정 ({@code bocho.worker.*}).
 *
 * @param enabled check.request 소비를 시작할지. false면 리스너가 멈춘 채로 뜬다 (테스트 기본값)
 * @param groupId 컨슈머 그룹. 같은 그룹의 워커끼리 파티션을 나눠 맡는다
 * @param concurrency 앱 하나가 돌리는 컨슈머 수 (파티션이 3개라 3이면 충분)
 * @param maxInFlight 동시에 진행 중인 확인 수 상한. 넘으면 새 지시서를 잠시 받지 않고 기다린다
 * @param staleAfter 예정 시각(scheduledAt)보다 이만큼 넘게 지난 지시서는 확인하지 않고 건너뛴다
 * @param statsIntervalMs 처리 건수 집계 로그(INFO) 주기
 * @param publishAttempts check.result 발행 시도 횟수 (실패하면 1초, 2초… 쉬고 다시)
 * @param publishTimeout 발행 한 번에 Kafka 응답을 기다리는 최대 시간
 */
@ConfigurationProperties("bocho.worker")
public record WorkerProperties(
		@DefaultValue("true") boolean enabled,
		@DefaultValue("bocho-worker") String groupId,
		@DefaultValue("3") int concurrency,
		@DefaultValue("200") int maxInFlight,
		@DefaultValue("60s") Duration staleAfter,
		@DefaultValue("10000") long statsIntervalMs,
		@DefaultValue("3") int publishAttempts,
		@DefaultValue("15s") Duration publishTimeout) {

}
