package com.bocho.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicLong;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.KafkaException;

import com.bocho.config.KafkaProducerLogConfig.ThrottledProducerListener;

/**
 * Kafka 발행 실패 로그: 메시지 내용 없이, 1분에 한 번 WARN.
 */
@ExtendWith(OutputCaptureExtension.class)
class KafkaProducerLogConfigTests {

	@Test
	void logsOneWarnPerMinuteWithoutMessageContent(CapturedOutput output) {
		AtomicLong now = new AtomicLong(1_000_000);
		ThrottledProducerListener listener = new ThrottledProducerListener(60_000, now::get);
		ProducerRecord<Object, Object> record = new ProducerRecord<>("check.request", "42",
				"{\"monitorId\":42,\"target\":\"secret-payload\"}");
		Exception error = new KafkaException("Send failed",
				new TimeoutException("Topic check.request not present in metadata after 5000 ms."));

		for (int i = 0; i < 30; i++) { // 30초 동안 1초마다 실패
			listener.onError(record, null, error);
			now.addAndGet(1000);
		}
		assertThat(countWarn(output)).isEqualTo(1);
		assertThat(listener.suppressedCount()).isEqualTo(29);

		now.addAndGet(31_000); // 1분 지남
		listener.onError(record, null, error);
		assertThat(countWarn(output)).isEqualTo(2);
		assertThat(output).contains("Kafka 발행 실패 (토픽 check.request): TimeoutException: Topic check.request not present")
			.contains("(지난 경고 뒤 29건 더 실패)")
			.doesNotContain("secret-payload")
			.doesNotContain("ERROR");
	}

	static long countWarn(CapturedOutput output) {
		return output.getAll().lines().filter(l -> l.contains("Kafka 발행 실패 (토픽")).count();
	}

}
