package com.bocho.connectivity;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 내 쪽 연결 끊김 감지 설정 ({@code bocho.connectivity.*}).
 *
 * @param referenceTargets 기준 대상. TCP는 {@code host:port}, PING은 {@code host}. 비우면 기능이 꺼진다(DISABLED)
 * @param checkIntervalMs 기준 대상을 확인하는 주기
 * @param timeout 기준 대상 하나를 기다리는 시간
 * @param lostAfter 모두 실패가 이 횟수만큼 이어지면 LOST
 */
@ConfigurationProperties("bocho.connectivity")
public record ConnectivityProperties(
		@DefaultValue({}) List<String> referenceTargets,
		@DefaultValue("10000") long checkIntervalMs,
		@DefaultValue("3s") Duration timeout,
		@DefaultValue("2") int lostAfter) {

	/** 빈 칸·공백을 뺀 기준 대상 */
	public List<String> targets() {
		return (this.referenceTargets == null) ? List.of()
				: this.referenceTargets.stream().map(String::strip).filter(t -> !t.isEmpty()).toList();
	}

}
