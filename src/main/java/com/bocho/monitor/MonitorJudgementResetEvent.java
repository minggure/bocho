package com.bocho.monitor;

/**
 * 연속 실패 횟수를 처음부터 다시 세야 할 때 {@link MonitorService}가 발행한다 (정지·재개·삭제, 방식·대상 변경).
 * 결과처리기가 DB 커밋 뒤에 받아서 Redis 카운터를 지운다. 상태(UP/DOWN)는 바꾸지 않는다.
 */
public record MonitorJudgementResetEvent(Long monitorId) {

}
