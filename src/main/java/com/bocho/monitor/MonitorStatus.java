package com.bocho.monitor;

/**
 * 모니터의 현재 상태. API로는 바꿀 수 없고 결과처리기({@code com.bocho.processor})가 갱신한다.
 * UNKNOWN → UP(첫 성공, 이벤트 없음) / UNKNOWN·UP → DOWN(연속 실패 기준 도달) / DOWN → UP(성공 1번 = 복구)
 */
public enum MonitorStatus {

	/** 아직 체크 결과 없음 */
	UNKNOWN,

	UP,

	DOWN

}
