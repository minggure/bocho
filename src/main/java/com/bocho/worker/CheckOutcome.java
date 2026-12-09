package com.bocho.worker;

import com.bocho.check.message.FailureReason;

/**
 * 확인 한 번의 판정. 걸린 시간·시각은 {@link CheckRunner}가 붙인다.
 */
record CheckOutcome(boolean success, Integer statusCode, FailureReason failureReason, String errorMessage) {

	static final int MAX_ERROR_LENGTH = 200;

	static CheckOutcome up(Integer statusCode) {
		return new CheckOutcome(true, statusCode, null, null);
	}

	static CheckOutcome down(FailureReason reason, Integer statusCode, String errorMessage) {
		return new CheckOutcome(false, statusCode, reason, shorten(errorMessage));
	}

	private static String shorten(String message) {
		if (message == null) {
			return null;
		}
		String oneLine = message.replaceAll("\\s+", " ").strip();
		return (oneLine.length() <= MAX_ERROR_LENGTH) ? oneLine : oneLine.substring(0, MAX_ERROR_LENGTH - 1) + "…";
	}

}
