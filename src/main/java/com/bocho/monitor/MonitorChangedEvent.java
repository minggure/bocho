package com.bocho.monitor;

/**
 * 대시보드에 보이는 모니터 정보가 바뀌었을 때 발행한다:
 * 등록·수정·삭제·정지·재개({@link MonitorService}), 상태 변경 UP↔DOWN·첫 UP(결과처리기).
 * 조회 쪽(com.bocho.query)이 DB 커밋 뒤에 받아서 대시보드 캐시를 지운다 → 다음 요청은 DB에서 새로 계산.
 */
public record MonitorChangedEvent(Long monitorId) {

}
