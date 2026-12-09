package com.bocho.processor;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import com.bocho.config.KafkaTopics;

/**
 * 아웃박스 중계: {@code status_event_outbox}에 쌓인 이벤트를 {@code monitor.status-changed}로 보내고, 보낸 행을 지운다.
 * <ul>
 * <li>상태 변경과 아웃박스 행은 같은 트랜잭션에 저장됐으므로, "DB는 바뀌었는데 이벤트가 영영 안 나가는" 일이 없다</li>
 * <li>Kafka가 죽어 있으면 보내지 못한 행이 그대로 남고, 다음 차례(1초 뒤)에 다시 보낸다</li>
 * <li>앱 여러 대: {@code FOR UPDATE SKIP LOCKED} — 다른 앱이 잡고 있는 행은 건너뛰고 남은 행만 가져간다</li>
 * <li>보냈는데 지우기 전에 앱이 죽으면 다시 보낸다(중복 가능) → 받는 쪽(6단계)이 eventId로 거른다</li>
 * </ul>
 */
@Component
class StatusEventRelay {

	private static final Logger log = LoggerFactory.getLogger(StatusEventRelay.class);

	static final int BATCH = 100;

	private final JdbcTemplate jdbc;

	private final TransactionTemplate transaction;

	private final KafkaTemplate<String, String> kafkaTemplate;

	private final ProcessorProperties properties;

	private final ProcessorStats stats;

	private volatile boolean failing;

	StatusEventRelay(JdbcTemplate jdbc, TransactionTemplate transaction, KafkaTemplate<String, String> kafkaTemplate,
			ProcessorProperties properties, ProcessorStats stats) {
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.kafkaTemplate = kafkaTemplate;
		this.properties = properties;
		this.stats = stats;
	}

	@Scheduled(fixedDelayString = "${bocho.processor.outbox-interval-ms:1000}")
	void tick() {
		if (this.properties.enabled()) {
			relay();
		}
	}

	/** @return 이번에 보낸 이벤트 수 */
	int relay() {
		Integer sent = this.transaction.execute(status -> {
			List<OutboxRow> rows = this.jdbc.query(
					"SELECT id, monitor_id, payload FROM status_event_outbox ORDER BY id LIMIT " + BATCH
							+ " FOR UPDATE SKIP LOCKED",
					(rs, n) -> new OutboxRow(rs.getLong(1), rs.getLong(2), rs.getString(3)));
			int count = 0;
			for (OutboxRow row : rows) {
				try {
					this.kafkaTemplate.send(KafkaTopics.MONITOR_STATUS_CHANGED, Long.toString(row.monitorId()),
							row.payload()).get(15, TimeUnit.SECONDS);
				}
				catch (Exception ex) {
					if (ex instanceof InterruptedException) {
						Thread.currentThread().interrupt();
					}
					if (!this.failing) { // Kafka 장애 동안 1초마다 같은 WARN을 찍지 않게 처음 한 번만
						log.warn("monitor.status-changed 발행 실패, 아웃박스에 남겨 두고 다시 시도: {}", ex.toString());
					}
					this.failing = true;
					break; // 순서를 지키기 위해 앞 이벤트가 실패하면 뒤 이벤트도 보내지 않는다
				}
				this.jdbc.update("DELETE FROM status_event_outbox WHERE id = ?", row.id());
				count++;
			}
			if (count > 0 && this.failing) {
				log.info("monitor.status-changed 발행 재개");
				this.failing = false;
			}
			return count;
		});
		int result = (sent != null) ? sent : 0;
		this.stats.recordPublished(result);
		return result;
	}

	/** 아직 못 보낸 이벤트 수 (집계 로그용) */
	long pending() {
		Long count = this.jdbc.queryForObject("SELECT COUNT(*) FROM status_event_outbox", Long.class);
		return (count != null) ? count : 0;
	}

	private record OutboxRow(long id, long monitorId, String payload) {
	}

}
