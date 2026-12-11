package com.bocho.check.message;

import java.time.OffsetDateTime;

import com.bocho.monitor.MonitorStatus;

/**
 * {@code monitor.status-changed} 토픽의 메시지 = 상황실이 전령(6단계 알림)에게 보내는 "상태 변경 통보".
 * 키 = monitorId. 같은 이벤트가 두 번 갈 수 있으므로(at-least-once) 받는 쪽은 eventId로 중복을 거른다.
 * Webhook URL은 넣지 않는다 — 알림이 DB에서 읽는다.
 *
 * @param eventId 이벤트마다 새 UUID
 * @param previousStatus 바뀌기 전 상태 (UNKNOWN·UP → DOWN, DOWN → UP)
 * @param failureReason DOWN이 된 이유 (복구면 null)
 * @param errorMessage DOWN이 된 확인의 오류 설명 (복구면 null)
 * @param incidentId 열리거나 닫힌 장애 이력 id
 * @param changedAt 상태를 바꾼 확인 결과의 확인 시각
 * @param downtimeSeconds 복구(DOWN → UP)일 때 장애 지속 시간(초). DOWN이 될 때는 null
 * @param webhookRegisteredAt 장애 중에 Webhook을 새로 넣어 보내는 "장애 진행 중" 알림이면 그 등록 시각. 보통 알림은 null
 */
public record MonitorStatusChangedMessage(
		String eventId,
		Long monitorId,
		String monitorName,
		MonitorStatus previousStatus,
		MonitorStatus currentStatus,
		FailureReason failureReason,
		String errorMessage,
		Long incidentId,
		OffsetDateTime changedAt,
		Long downtimeSeconds,
		OffsetDateTime webhookRegisteredAt) {

	/** 상태가 바뀔 때의 보통 통보 (webhookRegisteredAt 없음) */
	public MonitorStatusChangedMessage(String eventId, Long monitorId, String monitorName, MonitorStatus previousStatus,
			MonitorStatus currentStatus, FailureReason failureReason, String errorMessage, Long incidentId,
			OffsetDateTime changedAt, Long downtimeSeconds) {
		this(eventId, monitorId, monitorName, previousStatus, currentStatus, failureReason, errorMessage, incidentId,
				changedAt, downtimeSeconds, null);
	}

}
