package com.bocho.notifier;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.config.KafkaTopics;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 알림 입구: {@code monitor.status-changed}를 <b>한 건씩 차례로</b> 처리한다.
 * 키가 monitorId라 같은 모니터의 통보는 같은 칸(파티션)에 순서대로 있고, 한 칸은 컨슈머 한 명이 차례로 처리한다.
 * 재시도도 이 자리에서 기다리며 하므로 "장애" 알림이 끝나기 전에 "복구" 알림이 나가지 않는다.
 * 깨진 메시지는 WARN 후 건너뛴다.
 */
@Component
class StatusChangedListener {

	private static final Logger log = LoggerFactory.getLogger(StatusChangedListener.class);

	private final JsonMapper jsonMapper;

	private final StatusChangeNotifier notifier;

	StatusChangedListener(JsonMapper jsonMapper, StatusChangeNotifier notifier) {
		this.jsonMapper = jsonMapper;
		this.notifier = notifier;
	}

	@KafkaListener(topics = KafkaTopics.MONITOR_STATUS_CHANGED, groupId = "${bocho.notifier.group-id:bocho-notifier}",
			concurrency = "${bocho.notifier.concurrency:3}", autoStartup = "${bocho.notifier.enabled:true}",
			// 재시도로 한 건이 몇 분 걸릴 수 있다. 한 번에 1건만 가져오고, Kafka가 "멈춘 컨슈머"로 보는 기준을 10분으로
			// (기본: 최대 500건·5분 → 디스코드 장애 중 여러 건이 밀리면 5분을 넘겨 쫓겨나고, 같은 알림을 다시 보내게 된다)
			properties = { "max.poll.records=1", "max.poll.interval.ms=600000" })
	void onMessage(ConsumerRecord<String, String> record) throws InterruptedException {
		MonitorStatusChangedMessage event = parse(record);
		if (event != null) {
			this.notifier.handle(event, record.value());
		}
	}

	private MonitorStatusChangedMessage parse(ConsumerRecord<String, String> record) {
		try {
			if (record.value() == null) {
				throw new IllegalArgumentException("값이 비어 있음");
			}
			MonitorStatusChangedMessage event = this.jsonMapper.readValue(record.value(),
					MonitorStatusChangedMessage.class);
			if (event.eventId() == null || event.eventId().isBlank() || event.monitorId() == null
					|| event.currentStatus() == null || event.changedAt() == null) {
				throw new IllegalArgumentException("필수 값 누락 (eventId, monitorId, currentStatus, changedAt)");
			}
			return event;
		}
		catch (JacksonException | IllegalArgumentException ex) {
			String message = String.valueOf(ex.getMessage()).replaceAll("\\s+", " ");
			log.warn("형식이 깨진 monitor.status-changed 건너뜀 (partition={}, offset={}): {}", record.partition(),
					record.offset(), message.length() <= 200 ? message : message.substring(0, 199) + "…");
			return null;
		}
	}

}
