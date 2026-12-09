package com.bocho.check.message;

import java.time.OffsetDateTime;

import com.bocho.monitor.MonitorType;

/**
 * {@code check.result} 토픽의 메시지 = 워커가 결과처리기에 보내는 "순찰 보고서".
 * 키 = monitorId. 같은 보고서가 두 번 갈 수 있으므로(at-least-once) 받는 쪽은 requestId로 중복을 거른다.
 *
 * @param requestId 지시서({@link CheckRequestMessage})의 requestId 그대로
 * @param success UP이면 true
 * @param statusCode HTTP 응답 코드. HTTP가 아니거나 응답을 못 받았으면 null
 * @param responseTimeMs 확인에 걸린 시간(ms). DNS 조회부터 응답(또는 실패)까지
 * @param failureReason DOWN 이유. UP이면 null
 * @param errorMessage 짧은 오류 설명(최대 200자, 스택트레이스 없음). UP이면 null
 * @param scheduledAt 지시서의 원래 확인 예정 시각
 * @param checkedAt 확인이 끝난 시각
 */
public record CheckResultMessage(
		String requestId,
		Long monitorId,
		MonitorType type,
		boolean success,
		Integer statusCode,
		long responseTimeMs,
		FailureReason failureReason,
		String errorMessage,
		OffsetDateTime scheduledAt,
		OffsetDateTime checkedAt) {

}
