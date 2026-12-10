package com.bocho.query;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

/**
 * 대시보드 응답(JSON 글자 그대로)을 Redis에 잠깐 둔다. 키 {@value #KEY}, 수명 {@code bocho.query.dashboard-cache-ttl}(기본 5초).
 * <p>
 * <b>캐시는 있으면 좋은 것, 없어도 되는 것</b>이다. Redis가 죽거나 느려도 대시보드는 DB에서 계산해 200으로 답한다:
 * <ul>
 * <li>Redis 호출마다 {@code cache-timeout}(기본 300ms)까지만 기다린다. Redis 기본 제한 시간(60초)을 기다리지 않게</li>
 * <li>한 번 실패하면 {@code cache-retry-after}(기본 10초) 동안 Redis를 아예 건너뛴다. 요청마다 300ms씩 버리지 않게</li>
 * </ul>
 * JSON 글자를 그대로 저장·응답하는 이유: 다시 객체로 읽으면 시각의 +09:00이 UTC(Z)로 바뀔 수 있고, 읽기·쓰기 비용도 없앤다.
 */
@Component
class DashboardCache {

	static final String KEY = "bocho:dashboard";

	private static final Logger log = LoggerFactory.getLogger(DashboardCache.class);

	private final StringRedisTemplate redis;

	private final QueryProperties properties;

	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

	/** 이 시각(System.nanoTime)까지 Redis를 건너뛴다. 0이면 사용 */
	private volatile long skipUntilNanos;

	DashboardCache(StringRedisTemplate redis, QueryProperties properties) {
		this.redis = redis;
		this.properties = properties;
	}

	/** 캐시된 JSON. 없거나 Redis를 쓸 수 없으면 빈 값 */
	Optional<String> get() {
		return Optional.ofNullable(call("읽기", () -> this.redis.opsForValue().get(KEY)));
	}

	void put(String json) {
		call("저장", () -> {
			this.redis.opsForValue().set(KEY, json, this.properties.dashboardCacheTtl());
			return null;
		});
	}

	/** 바뀌었으니 지운다. 다음 요청은 DB에서 새로 계산한다. 실패해도(Redis 죽음) 수명이 지나면 저절로 사라진다 */
	void evict() {
		call("삭제", () -> this.redis.delete(KEY));
	}

	private <T> T call(String action, Supplier<T> operation) {
		if (System.nanoTime() - this.skipUntilNanos < 0) {
			return null;
		}
		try {
			return CompletableFuture.supplyAsync(operation, this.executor)
				.get(this.properties.cacheTimeout().toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		}
		catch (Exception ex) {
			Duration retryAfter = this.properties.cacheRetryAfter();
			this.skipUntilNanos = System.nanoTime() + retryAfter.toNanos();
			log.warn("대시보드 캐시 {} 실패 → {}초 동안 캐시 없이 DB에서 바로 계산합니다: {}", action, retryAfter.toSeconds(),
					(ex.getCause() != null) ? ex.getCause().toString() : ex.toString());
			return null;
		}
	}

	@PreDestroy
	void close() {
		this.executor.shutdownNow();
	}

}
