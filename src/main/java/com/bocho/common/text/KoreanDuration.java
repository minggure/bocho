package com.bocho.common.text;

/**
 * 초 → 한국어 기간 글자. 디스코드 알림(복구 카드의 "장애 시간")과 조회 API(장애 이력)가 함께 쓴다.
 */
public final class KoreanDuration {

	private KoreanDuration() {
	}

	/** 243 → "4분 3초", 3600 → "1시간", 90000 → "25시간", 0 → "0초", null → "알 수 없음" */
	public static String format(Long seconds) {
		if (seconds == null) {
			return "알 수 없음";
		}
		long h = seconds / 3600;
		long m = (seconds % 3600) / 60;
		long s = seconds % 60;
		StringBuilder text = new StringBuilder();
		if (h > 0) {
			text.append(h).append("시간 ");
		}
		if (m > 0) {
			text.append(m).append("분 ");
		}
		if (s > 0 || text.isEmpty()) {
			text.append(s).append("초");
		}
		return text.toString().trim();
	}

}
