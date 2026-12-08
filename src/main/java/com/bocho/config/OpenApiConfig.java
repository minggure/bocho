package com.bocho.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;

/**
 * Swagger UI: /swagger-ui.html, OpenAPI 문서: /v3/api-docs
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

	@Bean
	OpenAPI bochoOpenApi() {
		return new OpenAPI().info(new Info().title("Bocho API")
			.version("v1")
			.description("Bocho(보초) — 등록한 서버를 주기적으로 확인하고 장애 시 디스코드로 알려주는 서버 모니터링 서비스"));
	}

}
