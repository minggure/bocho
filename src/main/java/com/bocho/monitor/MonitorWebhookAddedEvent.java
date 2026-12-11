package com.bocho.monitor;

/**
 * 수정(PUT)으로 Webhook이 <b>없음 → 있음</b>이 되거나 <b>다른 주소로 바뀌었다</b>. 같은 주소로 다시 저장하거나 칸을 보내지 않으면(유지) 발행하지 않는다.
 * 알림 쪽이 <b>같은 트랜잭션 안에서</b> 받아, 모니터가 장애 중이면 "장애 진행 중" 알림 1건을 보낼 알림함에 넣는다.
 */
public record MonitorWebhookAddedEvent(Long monitorId) {

}
