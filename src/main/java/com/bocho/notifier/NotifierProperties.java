package com.bocho.notifier;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 알림 설정 ({@code bocho.notifier.*}).
 *
 * @param enabled 통보 소비·발송기를 켤지. 테스트 기본값은 false (테스트 알림 API는 항상 동작)
 * @param groupId 컨슈머 그룹
 * @param concurrency 컨슈머 수 (파티션 3개)
 * @param discordBaseUrl 디스코드 주소. Webhook URL의 경로(/api/webhooks/...)를 이 뒤에 붙여 보낸다. 테스트에서만 가짜 서버로
 * @param requestTimeout 한 번 보낼 때의 제한 시간
 * @param retryWindow 연결 실패·시간 초과·5xx·429면 알림함에 넣은 때부터 이 시간 동안 계속 다시 보낸다. 지나면 FAILED
 * @param initialBackoff 첫 재시도 간격. 다음부터 2배씩
 * @param maxBackoff 재시도 간격 상한
 * @param maxRetryAfter 429 응답의 "이만큼 기다려라" 상한
 * @param maxAge 상태 변경이 이보다 오래 전이면 보내지 않고 SKIPPED
 * @param username 디스코드에 보이는 보낸 이름
 * @param dispatchIntervalMs 발송기가 알림함을 확인하는 주기
 * @param claimTimeout 발송기 하나가 알림을 맡는 기한. 그 안에 끝내지 못하면(앱이 죽는 등) 다른 발송기가 이어받는다
 * @param maxConcurrentSends 동시에 보내는 최대 수 (모니터별 1건씩)
 */
@ConfigurationProperties("bocho.notifier")
public record NotifierProperties(
		@DefaultValue("true") boolean enabled,
		@DefaultValue("bocho-notifier") String groupId,
		@DefaultValue("3") int concurrency,
		@DefaultValue("https://discord.com") String discordBaseUrl,
		@DefaultValue("5s") Duration requestTimeout,
		@DefaultValue("1h") Duration retryWindow,
		@DefaultValue("1s") Duration initialBackoff,
		@DefaultValue("30s") Duration maxBackoff,
		@DefaultValue("60s") Duration maxRetryAfter,
		@DefaultValue("1h") Duration maxAge,
		@DefaultValue("Bocho") String username,
		@DefaultValue("1000") long dispatchIntervalMs,
		@DefaultValue("30s") Duration claimTimeout,
		@DefaultValue("20") int maxConcurrentSends) {

}
