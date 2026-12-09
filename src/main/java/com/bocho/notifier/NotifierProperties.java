package com.bocho.notifier;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 알림 설정 ({@code bocho.notifier.*}).
 *
 * @param enabled monitor.status-changed 소비를 할지. 테스트 기본값은 false (테스트 알림 API는 항상 동작)
 * @param groupId 컨슈머 그룹
 * @param concurrency 컨슈머 수 (파티션 3개)
 * @param discordBaseUrl 디스코드 주소. Webhook URL의 경로(/api/webhooks/...)를 이 뒤에 붙여 보낸다. 테스트에서만 가짜 서버로
 * @param requestTimeout 한 번 보낼 때의 제한 시간
 * @param maxAttempts 최대 보내 보는 횟수 (첫 시도 포함)
 * @param initialBackoff 5xx·연결 실패 뒤 첫 대기. 다음부터 2배씩
 * @param maxBackoff 대기 상한
 * @param maxRetryAfter 429 응답의 "이만큼 기다려라" 상한
 * @param maxAge 상태 변경이 이보다 오래 전이면 보내지 않고 SKIPPED
 * @param username 디스코드에 보이는 보낸 이름
 */
@ConfigurationProperties("bocho.notifier")
public record NotifierProperties(
		@DefaultValue("true") boolean enabled,
		@DefaultValue("bocho-notifier") String groupId,
		@DefaultValue("3") int concurrency,
		@DefaultValue("https://discord.com") String discordBaseUrl,
		@DefaultValue("5s") Duration requestTimeout,
		@DefaultValue("5") int maxAttempts,
		@DefaultValue("1s") Duration initialBackoff,
		@DefaultValue("30s") Duration maxBackoff,
		@DefaultValue("60s") Duration maxRetryAfter,
		@DefaultValue("1h") Duration maxAge,
		@DefaultValue("Bocho") String username) {

}
