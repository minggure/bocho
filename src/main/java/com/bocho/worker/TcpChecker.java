package com.bocho.worker;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import com.bocho.check.message.CheckRequestMessage;
import com.bocho.common.net.CheckTarget;
import com.bocho.monitor.MonitorType;

/**
 * TCP 확인: 검사를 통과한 IP의 포트로 연결이 되면 UP. 데이터는 보내지 않고 바로 닫는다.
 * IP가 여러 개면 남은 시간 안에서 차례로 시도한다.
 */
@Component
class TcpChecker implements Checker {

	@Override
	public MonitorType type() {
		return MonitorType.TCP;
	}

	@Override
	public CheckOutcome check(CheckRequestMessage request, CheckTarget target, List<InetAddress> addresses,
			Duration timeout) throws IOException {
		long deadline = System.nanoTime() + timeout.toNanos();
		IOException last = null;
		for (InetAddress address : addresses) {
			long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
			if (remainingMs <= 0) {
				break;
			}
			try (Socket socket = new Socket()) {
				socket.connect(new InetSocketAddress(address, target.port()), (int) Math.min(Integer.MAX_VALUE, remainingMs));
				return CheckOutcome.up(null);
			}
			catch (IOException ex) {
				last = ex;
			}
		}
		throw (last != null) ? last : new SocketTimeoutException("시간 초과");
	}

}
