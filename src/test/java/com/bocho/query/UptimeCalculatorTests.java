package com.bocho.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.bocho.query.UptimeCalculator.Result;
import com.bocho.query.UptimeCalculator.Span;

/**
 * 가동률 계산 단위 테스트 (DB 없이). 기간은 24시간, 지금 = 12-10 12:00.
 */
class UptimeCalculatorTests {

	static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 10, 12, 0);

	static final LocalDateTime FROM = NOW.minusHours(24);

	static final LocalDateTime LONG_AGO = NOW.minusDays(100);

	@Test
	void noIncidentIs100() {
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO, List.of(), List.of());
		assertThat(r.uptimePercent()).isEqualTo(100.0);
		assertThat(r.monitoredSeconds()).isEqualTo(86400);
		assertThat(r.downtimeSeconds()).isZero();
		assertThat(r.incidentCount()).isZero();
	}

	@Test
	void oneHourIncidentIn24HoursIs95_83() {
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO, List.of(span(-5, -4)), List.of());
		// (86400 − 3600) / 86400 = 95.8333… → 95.83
		assertThat(r.uptimePercent()).isEqualTo(95.83);
		assertThat(r.downtimeSeconds()).isEqualTo(3600);
		assertThat(r.incidentCount()).isEqualTo(1);
	}

	@Test
	void pauseDuringIncidentIsExcludedFromBothSides() {
		// 장애 2시간(−6h ~ −4h) 중 1시간(−5h ~ −4h)은 정지 → 장애 1시간, 감시 23시간
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO, List.of(span(-6, -4)), List.of(span(-5, -4)));
		assertThat(r.downtimeSeconds()).isEqualTo(3600);
		assertThat(r.pausedSeconds()).isEqualTo(3600);
		assertThat(r.monitoredSeconds()).isEqualTo(82800);
		// (82800 − 3600) / 82800 = 95.652… → 95.65
		assertThat(r.uptimePercent()).isEqualTo(95.65);
	}

	@Test
	void pausedWholePeriodIsNull() {
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO, List.of(),
				List.of(new Span(NOW.minusDays(3), null)));
		assertThat(r.uptimePercent()).isNull();
		assertThat(r.monitoredSeconds()).isZero();
		assertThat(r.pausedSeconds()).isEqualTo(86400);
	}

	@Test
	void newMonitorCountsOnlySinceCreation() {
		// 1시간 전에 등록, 그중 30분 장애 → 50.00
		Result r = UptimeCalculator.calculate(FROM, NOW, NOW.minusHours(1),
				List.of(new Span(NOW.minusMinutes(30), null)), List.of());
		assertThat(r.monitoredSeconds()).isEqualTo(3600);
		assertThat(r.downtimeSeconds()).isEqualTo(1800);
		assertThat(r.uptimePercent()).isEqualTo(50.0);
	}

	@Test
	void monitorCreatedJustNowIsNull() {
		assertThat(UptimeCalculator.calculate(FROM, NOW, NOW, List.of(), List.of()).uptimePercent()).isNull();
	}

	@Test
	void ongoingIncidentCountsUntilNow() {
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO, List.of(new Span(NOW.minusMinutes(30), null)),
				List.of());
		assertThat(r.downtimeSeconds()).isEqualTo(1800);
		// (86400 − 1800) / 86400 = 97.916… → 97.91
		assertThat(r.uptimePercent()).isEqualTo(97.91);
	}

	@Test
	void incidentStartedBeforePeriodIsCutAtPeriodStart() {
		// 26시간 전 ~ 23시간 전 장애 → 기간 안은 1시간
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO, List.of(span(-26, -23)), List.of());
		assertThat(r.downtimeSeconds()).isEqualTo(3600);
		assertThat(r.incidentCount()).isEqualTo(1);
	}

	@Test
	void incidentsOutsidePeriodAreIgnored() {
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO, List.of(span(-30, -25)), List.of());
		assertThat(r.uptimePercent()).isEqualTo(100.0);
		assertThat(r.incidentCount()).isZero();
	}

	@Test
	void tinyDowntimeIsNeverRoundedUpTo100() {
		// 24시간 중 1초 장애 = 99.9988… → 반올림이면 100.00이지만 버림이라 99.99
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO,
				List.of(new Span(NOW.minusHours(1), NOW.minusHours(1).plusSeconds(1))), List.of());
		assertThat(r.uptimePercent()).isEqualTo(99.99);
	}

	@Test
	void overlappingPausesAreNotCountedTwice() {
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO, List.of(),
				List.of(span(-10, -8), span(-9, -7)));
		assertThat(r.pausedSeconds()).isEqualTo(3 * 3600);
		assertThat(r.uptimePercent()).isEqualTo(100.0);
	}

	@Test
	void pauseCoveringWholeIncidentLeavesNoDowntime() {
		Result r = UptimeCalculator.calculate(FROM, NOW, LONG_AGO, List.of(span(-5, -4)), List.of(span(-6, -3)));
		assertThat(r.downtimeSeconds()).isZero();
		assertThat(r.uptimePercent()).isEqualTo(100.0);
	}

	/** 지금 기준 몇 시간 전 ~ 몇 시간 전 */
	static Span span(int startHours, int endHours) {
		return new Span(NOW.plusHours(startHours), NOW.plusHours(endHours));
	}

}
