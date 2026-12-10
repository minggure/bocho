package com.bocho.query;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 조회 API 설정 ({@code bocho.query.*}).
 *
 * @param dashboardCacheTtl 대시보드 응답을 Redis에 두는 시간. 바뀌면(상태 변경·등록·수정·삭제·정지·재개) 기다리지 않고 바로 지운다
 * @param cacheTimeout Redis 한 번 부를 때 기다리는 최대 시간. 넘으면 캐시 없이 DB에서 계산
 * @param cacheRetryAfter Redis가 한 번 실패하면 이 시간 동안 Redis를 건너뛴다 (요청마다 기다리지 않게)
 */
@ConfigurationProperties("bocho.query")
public record QueryProperties(
		@DefaultValue("5s") Duration dashboardCacheTtl,
		@DefaultValue("300ms") Duration cacheTimeout,
		@DefaultValue("10s") Duration cacheRetryAfter) {

}
