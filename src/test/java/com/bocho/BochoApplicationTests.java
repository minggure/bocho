package com.bocho;

import java.util.List;
import java.util.Map;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.TopicDescription;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaAdmin;

import com.bocho.config.KafkaTopics;

import static org.assertj.core.api.Assertions.assertThat;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class BochoApplicationTests {

	@Autowired
	KafkaAdmin kafkaAdmin;

	@Test
	void contextLoads() {
	}

	@Test
	void kafkaTopicsAreCreatedWithThreePartitions() throws Exception {
		try (AdminClient admin = AdminClient.create(kafkaAdmin.getConfigurationProperties())) {
			Map<String, TopicDescription> topics = admin
				.describeTopics(List.of(KafkaTopics.CHECK_REQUEST, KafkaTopics.CHECK_RESULT,
						KafkaTopics.MONITOR_STATUS_CHANGED))
				.allTopicNames()
				.get();

			assertThat(topics).hasSize(3);
			assertThat(topics.values())
				.allSatisfy(topic -> assertThat(topic.partitions()).hasSize(KafkaTopics.PARTITIONS));
		}
	}

}
