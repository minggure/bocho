package com.bocho.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.bocho.common.net.TargetSecurityProperties;

/**
 * 감시 대상 보안 설정(bocho.security.*)을 등록하고, 내부 주소 허용이 켜져 있으면 시작할 때 경고를 남긴다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TargetSecurityProperties.class)
public class TargetSecurityConfig {

	private static final Logger log = LoggerFactory.getLogger(TargetSecurityConfig.class);

	@Bean
	ApplicationRunner privateTargetWarning(TargetSecurityProperties properties) {
		return args -> {
			if (properties.allowPrivateTargets()) {
				log.warn("내부 주소(localhost·사설 IP) 감시 허용 중 — 개발용 설정입니다. 운영에서는 쓰지 마세요 "
						+ "(bocho.security.allow-private-targets=true)");
			}
		};
	}

}
