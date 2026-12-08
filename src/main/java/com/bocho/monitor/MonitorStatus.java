package com.bocho.monitor;

/**
 * 모니터의 현재 상태. API로는 바꿀 수 없고 결과처리기(5단계)가 갱신한다.
 */
public enum MonitorStatus {

	/** 아직 체크 결과 없음 */
	UNKNOWN,

	UP,

	DOWN

}
