package com.bocho.query;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.bocho.connectivity.ConnectivityMonitor;
import com.bocho.connectivity.ConnectivitySnapshot;
import com.bocho.monitor.MonitorStatus;
import com.bocho.monitor.MonitorType;
import com.bocho.query.dto.DashboardResponse;

import tools.jackson.databind.json.JsonMapper;

/**
 * 대시보드: 캐시에 있으면 그대로, 없으면 DB에서 계산해 캐시에 넣는다.
 */
@Service
public class DashboardService {

	private final QueryStore store;

	private final QueryTimes times;

	private final DashboardCache cache;

	private final JsonMapper jsonMapper;

	private final ConnectivityMonitor connectivity;

	DashboardService(QueryStore store, QueryTimes times, DashboardCache cache, JsonMapper jsonMapper,
			ConnectivityMonitor connectivity) {
		this.store = store;
		this.times = times;
		this.cache = cache;
		this.jsonMapper = jsonMapper;
		this.connectivity = connectivity;
	}

	/** @param json 응답 본문, @param cacheHit 캐시에서 왔는지 */
	public record Result(String json, boolean cacheHit) {
	}

	public Result dashboard() {
		Optional<String> cached = this.cache.get();
		if (cached.isPresent()) {
			return new Result(cached.get(), true);
		}
		String json = this.jsonMapper.writeValueAsString(compute());
		this.cache.put(json);
		return new Result(json, false);
	}

	/**
	 * DB에서 계산. 모니터가 몇 대든 SELECT 5번 (N+1 없음): 모니터 전체, 마지막 확인, 24시간 장애, 24시간 정지, FAILED 알림 수.
	 * 모니터별 24시간 가동률은 읽어 온 장애·정지 구간을 모니터별로 나눠 자바에서 계산한다.
	 */
	public DashboardResponse compute() {
		LocalDateTime now = this.times.now();
		LocalDateTime from = now.minus(UptimeRange.H24.length());
		List<QueryStore.MonitorRow> monitors = this.store.findAllMonitors();
		Map<Long, QueryStore.LastCheck> lastChecks = this.store.findLastChecks();
		Map<Long, List<QueryStore.SpanRow>> incidents = byMonitor(this.store.findIncidentSpans(null, from, now));
		Map<Long, List<QueryStore.SpanRow>> pauses = byMonitor(this.store.findPauseSpans(null, from, now));
		long failedNotifications = this.store.countFailedNotifications();

		int up = 0;
		int down = 0;
		int unknown = 0;
		int paused = 0;
		int openIncidents = 0;
		List<DashboardResponse.MonitorSummary> rows = new ArrayList<>();
		for (QueryStore.MonitorRow m : monitors) {
			MonitorStatus status = MonitorStatus.valueOf(m.status());
			if (!m.enabled()) {
				paused++;
			}
			else if (status == MonitorStatus.UP) {
				up++;
			}
			else if (status == MonitorStatus.DOWN) {
				down++;
			}
			else {
				unknown++;
			}
			List<QueryStore.SpanRow> monitorIncidents = incidents.getOrDefault(m.id(), List.of());
			LocalDateTime ongoingSince = monitorIncidents.stream()
				.filter(i -> i.end() == null)
				.map(QueryStore.SpanRow::start)
				.findFirst()
				.orElse(null);
			if (ongoingSince != null) {
				openIncidents++;
			}
			UptimeCalculator.Result uptime = UptimeCalculator.calculate(from, now, m.createdAt(),
					MonitorQueryService.toSpans(monitorIncidents),
					MonitorQueryService.toSpans(pauses.getOrDefault(m.id(), List.of())));
			QueryStore.LastCheck last = lastChecks.get(m.id());
			rows.add(new DashboardResponse.MonitorSummary(m.id(), m.name(), MonitorType.valueOf(m.type()), m.target(),
					status, !m.enabled(), m.hasWebhook(), this.times.toOffset(m.lastCheckedAt()),
					(last != null) ? last.responseTimeMs() : null, (last != null) ? last.success() : null,
					uptime.uptimePercent(), this.times.toOffset(ongoingSince)));
		}
		DashboardResponse.Summary summary = new DashboardResponse.Summary(monitors.size(), up, down, unknown, paused,
				openIncidents, failedNotifications);
		return new DashboardResponse(this.times.toOffset(now), summary, rows, connectivity());
	}

	/** 끊김 감지 상태. 바뀌면 캐시를 지우므로({@link DashboardCacheInvalidator}) 캐시에 들어 있어도 곧바로 새 값이 나간다 */
	private DashboardResponse.Connectivity connectivity() {
		ConnectivitySnapshot s = this.connectivity.current();
		return new DashboardResponse.Connectivity(s.status().name(),
				(s.since() != null) ? s.since().atZone(this.times.zone()).toOffsetDateTime() : null, s.referenceTargets());
	}

	private static Map<Long, List<QueryStore.SpanRow>> byMonitor(List<QueryStore.SpanRow> spans) {
		Map<Long, List<QueryStore.SpanRow>> map = new HashMap<>();
		for (QueryStore.SpanRow span : spans) {
			map.computeIfAbsent(span.monitorId(), id -> new ArrayList<>()).add(span);
		}
		return map;
	}

}
