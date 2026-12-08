package com.bocho.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.bocho.schedule.SchedulerProperties;

/**
 * {@code @Scheduled} 메서드를 실행하는 스케줄링 기능을 켜고, 스케줄러 설정값(bocho.scheduler.*)을 등록한다.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(SchedulerProperties.class)
public class SchedulingConfig {

}
