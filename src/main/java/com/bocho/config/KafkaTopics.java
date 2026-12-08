package com.bocho.config;

/**
 * Kafka 토픽 이름과 파티션 수를 한 곳에서 관리한다.
 */
public final class KafkaTopics {

	/** 스케줄러 → 워커: 체크 요청 */
	public static final String CHECK_REQUEST = "check.request";

	/** 워커 → 결과처리기: 체크 결과 */
	public static final String CHECK_RESULT = "check.result";

	/** 결과처리기 → 알림: UP ↔ DOWN 상태 변경 */
	public static final String MONITOR_STATUS_CHANGED = "monitor.status-changed";

	/** 토픽별 파티션 수 = 같은 컨슈머 그룹에서 병렬로 처리할 수 있는 최대 컨슈머 수 */
	public static final int PARTITIONS = 3;

	/** 단일 브로커 개발 환경이므로 복제 1 */
	public static final int REPLICAS = 1;

	private KafkaTopics() {
	}

}
