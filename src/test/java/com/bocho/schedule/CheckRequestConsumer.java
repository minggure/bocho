package com.bocho.schedule;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;

import com.bocho.config.KafkaTopics;

/**
 * 테스트에서 check.request 토픽을 읽는 컨슈머. 만든 시점 이후에 들어온 메시지만 읽는다.
 */
class CheckRequestConsumer implements AutoCloseable {

	private final KafkaConsumer<String, String> consumer;

	CheckRequestConsumer(String bootstrapServers) {
		this.consumer = new KafkaConsumer<>(Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
				ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(), ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
				false, ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
				ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class));
		List<TopicPartition> partitions = IntStream.range(0, KafkaTopics.PARTITIONS)
			.mapToObj(p -> new TopicPartition(KafkaTopics.CHECK_REQUEST, p))
			.toList();
		this.consumer.assign(partitions);
		this.consumer.seekToEnd(partitions);
		partitions.forEach(this.consumer::position); // seekToEnd는 게으르게 동작하므로 지금 위치를 확정
	}

	/** expected개가 올 때까지(최대 timeout) 읽고, 그 뒤 quiet 동안 더 들어오는 것까지 모아서 돌려준다 */
	List<ConsumerRecord<String, String>> poll(int expected, Duration timeout, Duration quiet) {
		List<ConsumerRecord<String, String>> records = new ArrayList<>();
		long deadline = System.nanoTime() + timeout.toNanos();
		while (records.size() < expected && System.nanoTime() < deadline) {
			this.consumer.poll(Duration.ofMillis(200)).forEach(records::add);
		}
		long quietDeadline = System.nanoTime() + quiet.toNanos();
		while (System.nanoTime() < quietDeadline) {
			this.consumer.poll(Duration.ofMillis(200)).forEach(records::add);
		}
		return records;
	}

	@Override
	public void close() {
		this.consumer.close();
	}

}
