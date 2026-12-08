package com.bocho.monitor;

/**
 * 체크 방식.
 */
public enum MonitorType {

	/** HTTP(S) 요청 후 응답 코드 확인. target 예: https://myblog.com/health */
	HTTP,

	/** TCP 포트 연결 확인. target 예: db.myserver.com:5432 */
	TCP,

	/** ICMP Ping. target 예: 8.8.8.8 */
	PING

}
