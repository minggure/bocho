package com.bocho.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * 앱 시작 시 KafkaAdmin이 아래 토픽을 생성한다 (이미 있으면 그대로 둔다).
 */
@Configuration(proxyBeanMethods = false)
public class KafkaTopicConfig {

	@Bean
	KafkaAdmin.NewTopics bochoTopics() {
		return new KafkaAdmin.NewTopics(
				topic(KafkaTopics.CHECK_REQUEST),
				topic(KafkaTopics.CHECK_RESULT),
				topic(KafkaTopics.MONITOR_STATUS_CHANGED),
				topic(KafkaTopics.MONITOR_STATUS_CHANGED_DLQ));
	}

	private static NewTopic topic(String name) {
		return TopicBuilder.name(name)
				.partitions(KafkaTopics.PARTITIONS)
				.replicas(KafkaTopics.REPLICAS)
				.build();
	}

}
