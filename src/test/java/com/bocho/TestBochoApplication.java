package com.bocho;

import org.springframework.boot.SpringApplication;

/**
 * docker compose 없이 Testcontainers 인프라로 앱을 띄울 때 사용 (IDE에서 실행).
 */
public class TestBochoApplication {

	public static void main(String[] args) {
		SpringApplication.from(BochoApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
