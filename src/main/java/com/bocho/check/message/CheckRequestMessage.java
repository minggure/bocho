package com.bocho.check.message;

import java.time.OffsetDateTime;

import com.bocho.monitor.MonitorType;

/**
 * {@code check.request} 토픽의 메시지 = 워커에게 보내는 "순찰 지시서".
 * 워커가 DB를 다시 보지 않아도 체크할 수 있도록 필요한 값을 모두 담는다.
 * 디스코드 Webhook URL은 체크에 필요 없고 민감 정보라 넣지 않는다.
 *
 * @param requestId 지시서마다 새로 만드는 UUID (중복 처리·추적용)
 * @param scheduledAt 원래 체크하기로 한 시각 (스케줄 점수). 실제 발행 시각과 차이 = 지연
 */
public record CheckRequestMessage(
		String requestId,
		Long monitorId,
		MonitorType type,
		String target,
		int timeoutSeconds,
		Integer expectedStatusMin,
		Integer expectedStatusMax,
		OffsetDateTime scheduledAt) {

}
