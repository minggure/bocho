package com.bocho.query;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 가동률 계산 (DB를 쓰지 않는 순수 계산). <b>시간 기준</b>:
 *
 * <pre>
 * 감시 시간 = 기간 − 정지 시간 − 모니터가 생기기 전 시간
 * 장애 시간 = 기간과 겹치는 장애(incident) 시간 − 그중 정지와 겹친 시간
 * 가동률   = (감시 시간 − 장애 시간) / 감시 시간 × 100   (소수 둘째 자리에서 버림)
 * </pre>
 *
 * 감시 시간이 0이면(기간 내내 정지, 방금 만든 모니터) 가동률은 null(= 데이터 없음).
 * 버림을 쓰는 이유: 장애가 조금이라도 있으면 100.00이 나오지 않게 (반올림하면 99.996 → 100.00).
 */
final class UptimeCalculator {

	private UptimeCalculator() {
	}

	/** 시간 구간. end = null 이면 아직 진행 중(장애 진행 중, 정지 중) */
	record Span(LocalDateTime start, LocalDateTime end) {
	}

	/**
	 * @param uptimePercent 가동률(%). 감시 시간이 없으면 null
	 * @param monitoredSeconds 감시 시간
	 * @param downtimeSeconds 장애 시간 (정지와 겹친 부분 제외)
	 * @param pausedSeconds 정지 시간 (모니터가 생긴 뒤, 기간 안)
	 * @param incidentCount 기간과 겹치는 장애 수
	 */
	record Result(Double uptimePercent, long monitoredSeconds, long downtimeSeconds, long pausedSeconds,
			int incidentCount) {
	}

	/**
	 * @param from 기간 시작 (예: 지금 − 24시간)
	 * @param now 기간 끝 (지금)
	 * @param createdAt 모니터 등록 시각. 이보다 앞은 감시 시간이 아니다
	 * @param incidents 이 모니터의 장애 (기간 밖이 섞여 있어도 된다)
	 * @param pauses 이 모니터의 정지 이력 (기간 밖이 섞여 있어도 된다)
	 */
	static Result calculate(LocalDateTime from, LocalDateTime now, LocalDateTime createdAt, List<Span> incidents,
			List<Span> pauses) {
		LocalDateTime start = (createdAt != null && createdAt.isAfter(from)) ? createdAt : from;
		if (!start.isBefore(now)) {
			return new Result(null, 0, 0, 0, 0);
		}
		List<Span> clippedIncidents = clip(incidents, start, now);
		List<Span> mergedIncidents = merge(clippedIncidents);
		List<Span> mergedPauses = merge(clip(pauses, start, now));

		long pausedMillis = total(mergedPauses);
		long downMillis = total(mergedIncidents) - overlap(mergedIncidents, mergedPauses);
		long monitoredMillis = millis(start, now) - pausedMillis;
		Double percent = null;
		if (monitoredMillis > 0) {
			percent = BigDecimal.valueOf(monitoredMillis - downMillis)
				.multiply(BigDecimal.valueOf(100))
				.divide(BigDecimal.valueOf(monitoredMillis), 2, RoundingMode.FLOOR)
				.max(BigDecimal.ZERO)
				.doubleValue();
		}
		return new Result(percent, Math.max(0, monitoredMillis) / 1000, Math.max(0, downMillis) / 1000,
				pausedMillis / 1000, clippedIncidents.size());
	}

	/** [start, now] 안으로 자른다. 겹치지 않는 구간은 버린다. 진행 중(end = null)은 now까지 */
	private static List<Span> clip(List<Span> spans, LocalDateTime start, LocalDateTime now) {
		List<Span> result = new ArrayList<>();
		for (Span span : spans) {
			LocalDateTime s = span.start().isAfter(start) ? span.start() : start;
			LocalDateTime e = (span.end() == null || span.end().isAfter(now)) ? now : span.end();
			if (s.isBefore(e)) {
				result.add(new Span(s, e));
			}
		}
		return result;
	}

	/** 시작순으로 정렬하고 겹치거나 맞닿은 구간을 합친다 (같은 시간을 두 번 세지 않게) */
	private static List<Span> merge(List<Span> spans) {
		List<Span> sorted = new ArrayList<>(spans);
		sorted.sort(Comparator.comparing(Span::start));
		List<Span> merged = new ArrayList<>();
		for (Span span : sorted) {
			if (!merged.isEmpty() && !span.start().isAfter(merged.getLast().end())) {
				Span last = merged.removeLast();
				merged.add(new Span(last.start(), span.end().isAfter(last.end()) ? span.end() : last.end()));
			}
			else {
				merged.add(span);
			}
		}
		return merged;
	}

	private static long total(List<Span> spans) {
		return spans.stream().mapToLong(span -> millis(span.start(), span.end())).sum();
	}

	/** 합쳐진(정렬·서로 안 겹침) 두 목록이 겹치는 시간의 합. 두 손가락으로 한 번씩만 훑는다 */
	private static long overlap(List<Span> a, List<Span> b) {
		long sum = 0;
		int i = 0;
		int j = 0;
		while (i < a.size() && j < b.size()) {
			LocalDateTime s = a.get(i).start().isAfter(b.get(j).start()) ? a.get(i).start() : b.get(j).start();
			LocalDateTime e = a.get(i).end().isBefore(b.get(j).end()) ? a.get(i).end() : b.get(j).end();
			if (s.isBefore(e)) {
				sum += millis(s, e);
			}
			if (a.get(i).end().isBefore(b.get(j).end())) {
				i++;
			}
			else {
				j++;
			}
		}
		return sum;
	}

	private static long millis(LocalDateTime start, LocalDateTime end) {
		return Duration.between(start, end).toMillis();
	}

}
