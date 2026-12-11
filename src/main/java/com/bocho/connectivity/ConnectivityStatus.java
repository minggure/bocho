package com.bocho.connectivity;

/**
 * 내 쪽(Bocho 서버) 네트워크 상태.
 */
public enum ConnectivityStatus {

	/** 기준 대상 중 하나 이상이 응답함 → 평소대로 판정 */
	OK,

	/** 기준 대상이 모두 연속으로 실패함 → 내 쪽 끊김으로 보고 실패를 장애로 세지 않음 */
	LOST,

	/** 기준 대상이 없어서 감지하지 않음 → 평소대로 판정 */
	DISABLED

}
