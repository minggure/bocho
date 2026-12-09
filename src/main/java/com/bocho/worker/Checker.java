package com.bocho.worker;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.common.net.CheckTarget;
import com.bocho.monitor.MonitorType;

/**
 * 방식별 확인 (HTTP·TCP·PING). 접속은 반드시 {@code addresses}(이미 내부 주소 검사를 통과한 IP)로만 한다.
 * 연결 실패 같은 예외는 던지면 {@link Failures}가 실패 이유로 바꾼다.
 */
interface Checker {

	MonitorType type();

	CheckOutcome check(CheckRequestMessage request, CheckTarget target, List<InetAddress> addresses, Duration timeout)
			throws Exception;

}
