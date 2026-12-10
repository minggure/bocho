package com.bocho.check.message;

/**
 * 확인 실패(DOWN) 이유. 대상이 DOWN인 것은 워커의 오류가 아니라 "정상적인 결과"다.
 * 한국어 설명({@link #description()})은 디스코드 알림과 조회 API가 함께 쓴다.
 */
public enum FailureReason {

	/** 제한 시간(timeoutSeconds) 안에 연결·응답이 끝나지 않음. PING은 응답 없음 */
	TIMEOUT("응답 시간 초과"),

	/** 대상이 연결을 거부함 (포트가 닫혀 있음) */
	CONNECTION_REFUSED("연결 거부 (포트 닫힘)"),

	/** 그 밖의 연결 오류 (경로 없음, 연결 끊김, 도달 불가 응답 등) */
	CONNECTION_FAILED("연결 실패 (네트워크 문제)"),

	/** 호스트 이름을 IP로 풀 수 없음 */
	DNS_FAILURE("도메인을 찾을 수 없음"),

	/** HTTP 응답 코드가 기대 범위 밖 (3xx 리다이렉트도 따라가지 않고 그대로 비교) */
	UNEXPECTED_STATUS("응답 코드 이상"),

	/** HTTPS 인증서·TLS 연결 오류 */
	SSL_ERROR("인증서(HTTPS) 오류"),

	/** 내부 주소로 풀려서 접속하지 않음 (SSRF 차단) */
	BLOCKED_ADDRESS("내부 주소 차단 (설정 확인 필요)"),

	/** 이 서버에서 ping을 보낼 수 없음 (명령 없음·권한 없음). 대상 상태를 알 수 없다는 뜻 */
	PING_UNAVAILABLE("서버에서 ping을 쓸 수 없음"),

	/** 분류되지 않은 오류 */
	UNKNOWN("알 수 없는 오류");

	private final String description;

	FailureReason(String description) {
		this.description = description;
	}

	/** 사람이 읽는 한국어 설명 (예: TIMEOUT → "응답 시간 초과") */
	public String description() {
		return this.description;
	}

	/**
	 * DB에 저장된 이유 코드(문자열)의 한국어 설명. null이면 null, 모르는 코드면 "알 수 없는 오류".
	 */
	public static String describe(String code) {
		if (code == null) {
			return null;
		}
		try {
			return valueOf(code).description();
		}
		catch (IllegalArgumentException ex) {
			return UNKNOWN.description();
		}
	}

}
