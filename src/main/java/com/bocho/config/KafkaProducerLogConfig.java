package com.bocho.config;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.support.ProducerListener;

/**
 * Kafka 발행 실패 로그 줄이기. Spring 기본({@code LoggingProducerListener})은 실패할 때마다 <b>메시지 내용(키·값)까지 담은 ERROR</b>를 찍어서,
 * Kafka가 꺼진 동안 스케줄러가 1초마다 보내는 지시서만큼 긴 ERROR가 쏟아졌다.
 * 대신 {@link ThrottledProducerListener}: 내용 없이 토픽과 원인만, 1분에 한 번 WARN(그사이 실패 건수 포함).
 * 실패한 메시지를 다시 보내는 일은 지금처럼 보내는 쪽(아웃박스 중계 등)이 한다.
 */
@Configuration(proxyBeanMethods = false)
public class KafkaProducerLogConfig {

	/** 이름이 kafkaProducerListener면 Spring Boot가 기본 리스너를 만들지 않고 이것을 KafkaTemplate에 쓴다 */
	@Bean
	ProducerListener<Object, Object> kafkaProducerListener() {
		return new ThrottledProducerListener(60_000, System::currentTimeMillis);
	}

	public static class ThrottledProducerListener implements ProducerListener<Object, Object> {

		private static final Logger log = LoggerFactory.getLogger(ThrottledProducerListener.class);

		private final long intervalMs;

		private final LongSupplier millis;

		/** 마지막으로 WARN을 찍은 시각 (처음엔 아주 옛날) */
		private final AtomicLong lastLoggedAt = new AtomicLong(Long.MIN_VALUE / 2);

		/** 마지막 WARN 뒤로 찍지 않은 실패 수 */
		private final AtomicLong suppressed = new AtomicLong();

		public ThrottledProducerListener(long intervalMs, LongSupplier millis) {
			this.intervalMs = intervalMs;
			this.millis = millis;
		}

		@Override
		public void onError(ProducerRecord<Object, Object> record, RecordMetadata metadata, Exception exception) {
			long now = this.millis.getAsLong();
			long last = this.lastLoggedAt.get();
			if (now - last < this.intervalMs || !this.lastLoggedAt.compareAndSet(last, now)) {
				this.suppressed.incrementAndGet();
				return;
			}
			long skipped = this.suppressed.getAndSet(0);
			log.warn("Kafka 발행 실패 (토픽 {}): {}{} — 보내는 쪽이 다시 시도합니다. 이 경고는 1분에 한 번만 찍습니다",
					(record != null) ? record.topic() : "?", summary(exception),
					(skipped > 0) ? " (지난 경고 뒤 " + skipped + "건 더 실패)" : "");
		}

		/** 원인 이름과 첫 줄만 (메시지 내용은 넣지 않는다) */
		static String summary(Exception exception) {
			Throwable root = exception;
			while (root.getCause() != null && root.getCause() != root) {
				root = root.getCause();
			}
			String message = String.valueOf(root.getMessage()).replaceAll("\\s+", " ");
			return root.getClass().getSimpleName() + ": " + ((message.length() <= 150) ? message : message.substring(0, 149) + "…");
		}

		long suppressedCount() {
			return this.suppressed.get();
		}

	}

}
