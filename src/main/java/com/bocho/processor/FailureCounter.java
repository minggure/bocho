package com.bocho.processor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 모니터별 연속 실패 횟수 (Redis 해시 {@code bocho:fail:{monitorId}}: fails = 연속 실패 수, last = 마지막으로 센 scheduledAt).
 * 한 결과를 세는 일(오래된 결과인지 비교 → last 갱신 → 성공이면 0, 실패면 +1)을 Lua 스크립트 하나로 한 번에 한다.
 * 앱이 여러 대여도 Redis가 스크립트를 하나씩 실행하므로 서로 끼어들지 못한다.
 */
@Component
public class FailureCounter {

	public static final String KEY_PREFIX = "bocho:fail:";

	/** 판정에 쓰지 않은 결과 (이미 센 것보다 예정 시각이 같거나 이전 = 오래된 결과 또는 같은 보고서 중복) */
	public static final long STALE = -1;

	/** 오래 결과가 안 오는 모니터(삭제 등)의 키가 남지 않게. 결과가 올 때마다 다시 늘어난다 */
	private static final Duration KEY_TTL = Duration.ofDays(7);

	private static final DefaultRedisScript<Long> COUNT = new DefaultRedisScript<>("""
			local last = tonumber(redis.call('HGET', KEYS[1], 'last') or '-1')
			local at = tonumber(ARGV[1])
			if at <= last then
			  return -1
			end
			redis.call('HSET', KEYS[1], 'last', ARGV[1])
			local fails = 0
			if ARGV[2] == '1' then
			  redis.call('HSET', KEYS[1], 'fails', 0)
			else
			  fails = redis.call('HINCRBY', KEYS[1], 'fails', 1)
			end
			redis.call('EXPIRE', KEYS[1], ARGV[3])
			return fails""", Long.class);

	private final StringRedisTemplate redis;

	public FailureCounter(StringRedisTemplate redis) {
		this.redis = redis;
	}

	/**
	 * @param scheduledAtMillis 결과의 확인 예정 시각
	 * @param success 성공이면 횟수를 0으로, 실패면 +1
	 * @return 반영 후 연속 실패 수(성공이면 0), 오래된 결과면 {@link #STALE}
	 */
	public long count(long monitorId, long scheduledAtMillis, boolean success) {
		Long result = this.redis.execute(COUNT, List.of(KEY_PREFIX + monitorId), Long.toString(scheduledAtMillis),
				success ? "1" : "0", Long.toString(KEY_TTL.toSeconds()));
		return (result != null) ? result : STALE;
	}

	/** 정지·재개·삭제·대상 변경 때: 처음부터 다시 센다 */
	public void reset(long monitorId) {
		this.redis.delete(KEY_PREFIX + monitorId);
	}

	/**
	 * 모든 모니터의 횟수를 지운다 (내 쪽 끊김이 시작·끝날 때). SCAN으로 조금씩 찾아서 Redis를 오래 붙잡지 않는다.
	 * @return 지운 키 수
	 */
	public long resetAll() {
		List<String> keys = new ArrayList<>();
		try (Cursor<String> cursor = this.redis.scan(ScanOptions.scanOptions().match(KEY_PREFIX + "*").count(500).build())) {
			cursor.forEachRemaining(keys::add);
		}
		if (keys.isEmpty()) {
			return 0;
		}
		Long deleted = this.redis.delete(keys);
		return (deleted != null) ? deleted : 0;
	}

}
