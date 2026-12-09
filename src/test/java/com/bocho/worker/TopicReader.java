package com.bocho.worker;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;

import com.bocho.config.KafkaTopics;

/**
 * 테스트에서 토픽 하나를 읽는다. 만든 시점 이후에 들어온 메시지만 본다.
 */
public class TopicReader implements AutoCloseable {

	private final KafkaConsumer<String, String> consumer;

	private final List<ConsumerRecord<String, String>> received = new CopyOnWriteArrayList<>();

	public TopicReader(String bootstrapServers, String topic) {
		this.consumer = new KafkaConsumer<>(Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
				ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(), ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
				false, ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
				ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class));
		List<TopicPartition> partitions = IntStream.range(0, KafkaTopics.PARTITIONS)
			.mapToObj(p -> new TopicPartition(topic, p))
			.toList();
		this.consumer.assign(partitions);
		this.consumer.seekToEnd(partitions);
		partitions.forEach(this.consumer::position);
	}

	/** 조건에 맞는 메시지가 올 때까지(최대 timeout) 읽는다 */
	public Optional<ConsumerRecord<String, String>> await(Predicate<ConsumerRecord<String, String>> condition,
			Duration timeout) {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (true) {
			Optional<ConsumerRecord<String, String>> found = this.received.stream().filter(condition).findFirst();
			if (found.isPresent() || System.nanoTime() > deadline) {
				return found;
			}
			this.consumer.poll(Duration.ofMillis(100)).forEach(this.received::add);
		}
	}

	/** 지금까지 받은 것 + duration 동안 더 받은 것 */
	public List<ConsumerRecord<String, String>> drain(Duration duration) {
		long deadline = System.nanoTime() + duration.toNanos();
		while (System.nanoTime() < deadline) {
			this.consumer.poll(Duration.ofMillis(100)).forEach(this.received::add);
		}
		return List.copyOf(this.received);
	}

	@Override
	public void close() {
		this.consumer.close();
	}

}
