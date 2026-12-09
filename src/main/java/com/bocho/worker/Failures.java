package com.bocho.worker;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.UnknownHostException;

import javax.net.ssl.SSLException;

import com.bocho.check.message.FailureReason;

/**
 * 확인 중 난 예외 → 실패 이유. 메시지는 "예외 이름: 설명" 한 줄 (스택트레이스 없음).
 */
final class Failures {

	private Failures() {
	}

	static CheckOutcome classify(Throwable ex) {
		return CheckOutcome.down(reasonOf(ex), null, describe(ex));
	}

	static FailureReason reasonOf(Throwable ex) {
		// SocketTimeoutException, HttpClient의 ConnectTimeoutException 모두 InterruptedIOException
		if (ex instanceof InterruptedIOException) {
			return FailureReason.TIMEOUT;
		}
		if (ex instanceof UnknownHostException) {
			return FailureReason.DNS_FAILURE;
		}
		if (ex instanceof ConnectException) { // HttpHostConnectException 포함 (연결 거부)
			return FailureReason.CONNECTION_REFUSED;
		}
		if (ex instanceof SSLException) {
			return FailureReason.SSL_ERROR;
		}
		if (ex instanceof IOException) {
			return FailureReason.CONNECTION_FAILED;
		}
		return FailureReason.UNKNOWN;
	}

	static String describe(Throwable ex) {
		String message = ex.getMessage();
		return ex.getClass().getSimpleName() + ((message == null) ? "" : ": " + message);
	}

}
