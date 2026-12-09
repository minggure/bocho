package com.bocho.processor;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 결과처리기 설정 ({@code bocho.processor.*}).
 *
 * @param enabled check.result 소비·이벤트 중계·기록 삭제를 할지. 테스트 기본값은 false
 * @param groupId 컨슈머 그룹
 * @param concurrency 컨슈머 수 (파티션 3개)
 * @param failureThreshold 이 횟수만큼 연속 실패하면 DOWN (모든 모니터 공통)
 * @param retentionDays 확인 기록 보관 일수. 지나면 삭제 (장애 이력은 지우지 않음)
 * @param retentionCron 기록 삭제 실행 시각 (cron, 기본 매일 03:30)
 * @param retentionChunkSize 한 번에 지우는 최대 행 수 (테이블을 오래 잠그지 않게 나눠서 삭제)
 * @param outboxIntervalMs 아웃박스(못 보낸 이벤트)를 확인하는 주기
 * @param pingUnavailableWarnInterval 같은 모니터의 PING_UNAVAILABLE 경고를 다시 찍기까지의 간격
 * @param statsIntervalMs 처리 건수 집계 로그 주기
 */
@ConfigurationProperties("bocho.processor")
public record ProcessorProperties(
		@DefaultValue("true") boolean enabled,
		@DefaultValue("bocho-processor") String groupId,
		@DefaultValue("3") int concurrency,
		@DefaultValue("3") int failureThreshold,
		@DefaultValue("30") int retentionDays,
		@DefaultValue("0 30 3 * * *") String retentionCron,
		@DefaultValue("1000") int retentionChunkSize,
		@DefaultValue("1000") long outboxIntervalMs,
		@DefaultValue("10m") Duration pingUnavailableWarnInterval,
		@DefaultValue("10000") long statsIntervalMs) {

}
