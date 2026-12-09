package com.bocho.schedule;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis 하나로 여러 앱 인스턴스 사이의 락을 잡는다 (분산 락).
 * <ul>
 * <li>획득: {@code SET key token EX ttl NX} — 키가 없을 때만 저장 + 만료 시간(초).
 * Spring Data Redis는 ttl이 초 단위로 떨어지면(기본 30s) EX로, 밀리초가 남으면 PX로 보낸다</li>
 * <li>해제: 값이 내 토큰과 같을 때만 삭제 (Lua 스크립트로 비교와 삭제를 한 번에)</li>
 * </ul>
 */
@Component
public class RedisLock {

	private static final DefaultRedisScript<Long> RELEASE_IF_OWNER = new DefaultRedisScript<>("""
			if redis.call('GET', KEYS[1]) == ARGV[1] then
			  return redis.call('DEL', KEYS[1])
			else
			  return 0
			end""", Long.class);

	private final StringRedisTemplate redis;

	public RedisLock(StringRedisTemplate redis) {
		this.redis = redis;
	}

	/**
	 * @return 획득하면 토큰(해제할 때 필요), 이미 누가 쥐고 있으면 빈 값
	 */
	public Optional<String> tryAcquire(String key, Duration ttl) {
		String token = UUID.randomUUID().toString();
		Boolean acquired = this.redis.opsForValue().setIfAbsent(key, token, ttl);
		return Boolean.TRUE.equals(acquired) ? Optional.of(token) : Optional.empty();
	}

	/**
	 * 내가 쥔 락일 때만 푼다. 만료돼서 다른 인스턴스가 이미 새로 잡은 락은 건드리지 않는다.
	 * @return 실제로 풀었으면 true
	 */
	public boolean release(String key, String token) {
		Long deleted = this.redis.execute(RELEASE_IF_OWNER, List.of(key), token);
		return deleted != null && deleted > 0;
	}

}
