package com.bocho.query;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.bocho.check.message.FailureReason;
import com.bocho.common.error.BusinessException;
import com.bocho.common.error.ErrorCode;
import com.bocho.common.text.KoreanDuration;
import com.bocho.common.web.PageResponse;
import com.bocho.monitor.MonitorNotFoundException;
import com.bocho.query.dto.CheckResultResponse;
import com.bocho.query.dto.IncidentResponse;
import com.bocho.query.dto.ResponseTimesResponse;
import com.bocho.query.dto.UptimeResponse;

/**
 * 모니터 한 대의 기록 조회: 가동률, 확인 기록, 응답 시간 그래프, 장애 이력. 그리고 전체 장애 이력.
 */
@Service
public class MonitorQueryService {

	private final QueryStore store;

	private final QueryTimes times;

	MonitorQueryService(QueryStore store, QueryTimes times) {
		this.store = store;
		this.times = times;
	}

	/** 24h / 7d / 30d 가동률. 30일치 장애·정지 구간을 한 번씩만 읽고 세 기간을 모두 계산한다 */
	public UptimeResponse uptime(long monitorId) {
		QueryStore.MonitorRow monitor = monitor(monitorId);
		LocalDateTime now = this.times.now();
		LocalDateTime longest = now.minus(UptimeRange.D30.length());
		List<UptimeCalculator.Span> incidents = toSpans(this.store.findIncidentSpans(monitorId, longest, now));
		List<UptimeCalculator.Span> pauses = toSpans(this.store.findPauseSpans(monitorId, longest, now));
		List<UptimeResponse.Period> periods = new ArrayList<>();
		for (UptimeRange range : UptimeRange.values()) {
			LocalDateTime from = now.minus(range.length());
			UptimeCalculator.Result r = UptimeCalculator.calculate(from, now, monitor.createdAt(), incidents, pauses);
			periods.add(new UptimeResponse.Period(range.label(), this.times.toOffset(from), this.times.toOffset(now),
					r.uptimePercent(), r.monitoredSeconds(), r.downtimeSeconds(), r.pausedSeconds(),
					r.incidentCount()));
		}
		return new UptimeResponse(monitorId, this.times.toOffset(now), periods);
	}

	/** 확인 기록 (최신순). from ≤ 확인 시각 &lt; to, success = true/false/null(전부) */
	public PageResponse<CheckResultResponse> checks(long monitorId, int page, int size, OffsetDateTime from,
			OffsetDateTime to, Boolean success) {
		monitor(monitorId);
		if (from != null && to != null && !from.isBefore(to)) {
			throw new BusinessException(ErrorCode.INVALID_INPUT, "from은 to보다 앞이어야 합니다.");
		}
		LocalDateTime localFrom = this.times.toLocal(from);
		LocalDateTime localTo = this.times.toLocal(to);
		long total = this.store.countChecks(monitorId, localFrom, localTo, success);
		List<CheckResultResponse> content = (total == 0) ? List.of()
				: this.store.findChecks(monitorId, localFrom, localTo, success, size, (long) page * size)
					.stream()
					.map(c -> new CheckResultResponse(c.id(), this.times.toOffset(c.checkedAt()), c.success(),
							c.statusCode(), c.responseTimeMs(), c.failureReason(),
							FailureReason.describe(c.failureReason()), c.errorMessage()))
					.toList();
		return page(content, page, size, total);
	}

	/**
	 * 응답 시간 그래프. 기간을 구간(24h=5분, 7d=1시간, 30d=6시간)으로 나눠 구간마다 평균·최대·확인 수·실패 수.
	 * 구간 경계는 앱 시간대의 정각에 맞춘다(예: 6시간 = 0·6·12·18시). 확인이 없는 구간도 빈 값으로 넣는다(그래프에 끊김으로 보이게).
	 */
	public ResponseTimesResponse responseTimes(long monitorId, String rangeLabel) {
		UptimeRange range = UptimeRange.parse(rangeLabel);
		monitor(monitorId);
		LocalDateTime now = this.times.now();
		long bucketSeconds = range.bucket().toSeconds();
		LocalDateTime origin = alignDown(now.minus(range.length()), bucketSeconds);
		Map<Long, QueryStore.BucketRow> rows = new HashMap<>();
		for (QueryStore.BucketRow row : this.store.findResponseTimeBuckets(monitorId, origin, now, bucketSeconds)) {
			rows.put(row.index(), row);
		}
		long lastIndex = Duration.between(origin, now).toSeconds() / bucketSeconds;
		List<ResponseTimesResponse.Bucket> buckets = new ArrayList<>();
		for (long i = 0; i <= lastIndex; i++) {
			QueryStore.BucketRow row = rows.get(i);
			OffsetDateTime start = this.times.toOffset(origin.plusSeconds(i * bucketSeconds));
			buckets.add((row == null) ? new ResponseTimesResponse.Bucket(start, null, null, 0, 0)
					: new ResponseTimesResponse.Bucket(start, row.avgMs(), row.maxMs(), row.checks(), row.failures()));
		}
		return new ResponseTimesResponse(monitorId, range.label(), bucketSeconds / 60, this.times.toOffset(origin),
				this.times.toOffset(now), buckets);
	}

	/** 그 모니터의 장애 이력 (시작 최신순) */
	public PageResponse<IncidentResponse> monitorIncidents(long monitorId, int page, int size) {
		monitor(monitorId);
		return incidents(monitorId, null, page, size);
	}

	/**
	 * 전체 장애 이력 (시작 최신순).
	 * @param status OPEN = 진행 중만, CLOSED = 끝난 것만, null = 전부. 그 밖이면 400
	 */
	public PageResponse<IncidentResponse> allIncidents(String status, int page, int size) {
		Boolean open = null;
		if (status != null && !status.isBlank()) {
			if ("OPEN".equalsIgnoreCase(status)) {
				open = true;
			}
			else if ("CLOSED".equalsIgnoreCase(status)) {
				open = false;
			}
			else {
				throw new BusinessException(ErrorCode.INVALID_INPUT, "status는 OPEN 또는 CLOSED여야 합니다.");
			}
		}
		return incidents(null, open, page, size);
	}

	private PageResponse<IncidentResponse> incidents(Long monitorId, Boolean open, int page, int size) {
		long total = this.store.countIncidents(monitorId, open);
		LocalDateTime now = this.times.now();
		List<IncidentResponse> content = (total == 0) ? List.of()
				: this.store.findIncidents(monitorId, open, size, (long) page * size)
					.stream()
					.map(i -> toIncident(i, now))
					.toList();
		return page(content, page, size, total);
	}

	private IncidentResponse toIncident(QueryStore.IncidentRow i, LocalDateTime now) {
		LocalDateTime end = (i.endedAt() != null) ? i.endedAt() : now;
		long seconds = Math.max(0, Duration.between(i.startedAt(), end).toSeconds());
		return new IncidentResponse(i.id(), i.monitorId(), i.monitorName(), this.times.toOffset(i.startedAt()),
				this.times.toOffset(i.endedAt()), i.endedAt() == null, seconds, KoreanDuration.format(seconds),
				i.failureReason(), FailureReason.describe(i.failureReason()), i.errorMessage());
	}

	private QueryStore.MonitorRow monitor(long monitorId) {
		return this.store.findMonitor(monitorId).orElseThrow(() -> new MonitorNotFoundException(monitorId));
	}

	static List<UptimeCalculator.Span> toSpans(List<QueryStore.SpanRow> rows) {
		return rows.stream().map(r -> new UptimeCalculator.Span(r.start(), r.end())).toList();
	}

	/** 구간 길이의 배수로 내림 (앱 시간대 기준 정각). 예: 6시간 → 0·6·12·18시, 5분 → :00·:05·… */
	static LocalDateTime alignDown(LocalDateTime time, long bucketSeconds) {
		long epoch = time.toEpochSecond(ZoneOffset.UTC);
		return LocalDateTime.ofEpochSecond(Math.floorDiv(epoch, bucketSeconds) * bucketSeconds, 0, ZoneOffset.UTC);
	}

	private static <T> PageResponse<T> page(List<T> content, int page, int size, long total) {
		return new PageResponse<>(content, page, size, total, (int) ((total + size - 1) / size));
	}

}
