package com.bocho.query;

import java.time.Duration;

import com.bocho.common.error.BusinessException;
import com.bocho.common.error.ErrorCode;

/**
 * 조회 기간. 가동률과 응답 시간 그래프가 함께 쓴다.
 * 그래프는 기간마다 묶는 구간(bucket) 크기가 다르다: 점이 너무 많지도 적지도 않게 (24h=289개, 7d=169개, 30d=121개 정도).
 */
public enum UptimeRange {

	H24("24h", Duration.ofHours(24), Duration.ofMinutes(5)),

	D7("7d", Duration.ofDays(7), Duration.ofHours(1)),

	D30("30d", Duration.ofDays(30), Duration.ofHours(6));

	private final String label;

	private final Duration length;

	private final Duration bucket;

	UptimeRange(String label, Duration length, Duration bucket) {
		this.label = label;
		this.length = length;
		this.bucket = bucket;
	}

	public String label() {
		return this.label;
	}

	public Duration length() {
		return this.length;
	}

	public Duration bucket() {
		return this.bucket;
	}

	/** "24h" / "7d" / "30d" → 값. 그 밖이면 400 */
	public static UptimeRange parse(String label) {
		for (UptimeRange range : values()) {
			if (range.label.equalsIgnoreCase(label)) {
				return range;
			}
		}
		throw new BusinessException(ErrorCode.INVALID_INPUT, "range는 24h, 7d, 30d 중 하나여야 합니다.");
	}

}
