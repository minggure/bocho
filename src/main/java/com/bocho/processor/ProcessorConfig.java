package com.bocho.processor;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * 결과처리기 설정값(bocho.processor.*)과 Kafka 리스너 오류 처리.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ProcessorProperties.class)
class ProcessorConfig {

	/**
	 * 리스너가 예외를 던지면(예: DB가 잠깐 죽음) 같은 묶음을 1초 간격으로 최대 9번 더 시도한 뒤 로그를 남기고 넘어간다.
	 * 기본값은 쉬지 않고 바로 다시 시도라서, DB가 몇 초만 멈춰도 결과를 버리게 된다.
	 * (깨진 메시지는 리스너가 직접 건너뛰므로 여기까지 오지 않는다)
	 */
	@Bean
	CommonErrorHandler kafkaErrorHandler() {
		return new DefaultErrorHandler(new FixedBackOff(1000L, 9));
	}

}
