package com.bocho.schedule;

import java.util.List;
import java.util.Set;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 모니터별 "다음 체크 시각"을 Redis Sorted Set(ZSET)에 보관한다.
 * <ul>
 * <li>key = {@value #KEY}</li>
 * <li>member = monitorId (문자열)</li>
 * <li>score = 다음 체크 시각 (epoch millis)</li>
 * </ul>
 * score가 정렬돼 있으므로 "score ≤ 지금"인 것만 앞에서부터 꺼내면 체크할 모니터가 된다.
 */
@Component
public class MonitorScheduleStore {

	public static final String KEY = "bocho:schedule";

	/** 이미 있는 member일 때만 score를 바꾼다 (ZADD XX). 그 사이 정지·삭제로 빠진 모니터를 되살리지 않기 위함 */
	private static final DefaultRedisScript<Long> UPDATE_IF_PRESENT = new DefaultRedisScript<>(
			"return redis.call('ZADD', KEYS[1], 'XX', 'CH', ARGV[1], ARGV[2])", Long.class);

	private final StringRedisTemplate redis;

	public MonitorScheduleStore(StringRedisTemplate redis) {
		this.redis = redis;
	}

	/** 추가 또는 덮어쓰기 */
	public void schedule(Long monitorId, long epochMillis) {
		this.redis.opsForZSet().add(KEY, monitorId.toString(), epochMillis);
	}

	/** 없을 때만 추가 (ZADD NX). 이미 있으면 기존 시각 유지 */
	public boolean scheduleIfAbsent(Long monitorId, long epochMillis) {
		return Boolean.TRUE.equals(this.redis.opsForZSet().addIfAbsent(KEY, monitorId.toString(), epochMillis));
	}

	/** 있을 때만 시각 변경 (ZADD XX) */
	public boolean rescheduleIfPresent(Long monitorId, long epochMillis) {
		Long changed = this.redis.execute(UPDATE_IF_PRESENT, List.of(KEY), Long.toString(epochMillis),
				monitorId.toString());
		return changed != null && changed > 0;
	}

	public void remove(Long monitorId) {
		this.redis.opsForZSet().remove(KEY, monitorId.toString());
	}

	/** score ≤ nowMillis 인 모니터를 시각이 이른 순으로 최대 limit개 */
	public List<DueMonitor> findDue(long nowMillis, int limit) {
		Set<TypedTuple<String>> tuples = this.redis.opsForZSet()
			.rangeByScoreWithScores(KEY, Double.NEGATIVE_INFINITY, nowMillis, 0, limit);
		if (tuples == null) {
			return List.of();
		}
		return tuples.stream()
			.map(tuple -> new DueMonitor(Long.valueOf(tuple.getValue()), tuple.getScore().longValue()))
			.toList();
	}

	/** 스케줄에 있는 모든 monitorId */
	public Set<Long> allMonitorIds() {
		Set<String> members = this.redis.opsForZSet().range(KEY, 0, -1);
		if (members == null) {
			return Set.of();
		}
		return members.stream().map(Long::valueOf).collect(java.util.stream.Collectors.toSet());
	}

	/** 다음 체크 시각, 없으면 null */
	public Long scoreOf(Long monitorId) {
		Double score = this.redis.opsForZSet().score(KEY, monitorId.toString());
		return (score != null) ? score.longValue() : null;
	}

	/**
	 * @param monitorId 모니터 id
	 * @param scheduledAtMillis 원래 체크하기로 한 시각 (score)
	 */
	public record DueMonitor(Long monitorId, long scheduledAtMillis) {
	}

}
