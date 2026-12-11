package com.bocho.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.QueryTimeoutException;

/**
 * Redis가 멈춰 차례마다 실패해도 ERROR(스택 트레이스)가 쏟아지지 않고 WARN 한 줄, 회복하면 INFO 한 줄.
 */
@ExtendWith(OutputCaptureExtension.class)
class CheckSchedulerTriggerTests {

	@Test
	void repeatedFailuresLogOneWarnAndRecoveryLogsInfo(CapturedOutput output) {
		CheckScheduler scheduler = mock(CheckScheduler.class);
		when(scheduler.runOnce()).thenThrow(new QueryTimeoutException("Redis command timed out"))
			.thenThrow(new QueryTimeoutException("Redis command timed out"))
			.thenThrow(new QueryTimeoutException("Redis command timed out"))
			.thenThrow(new QueryTimeoutException("Redis command timed out"))
			.thenThrow(new QueryTimeoutException("Redis command timed out"))
			.thenReturn(null);
		CheckSchedulerTrigger trigger = new CheckSchedulerTrigger(scheduler);
		for (int i = 0; i < 6; i++) {
			trigger.tick(); // 예외가 밖으로 나가지 않는다
		}
		assertThat(output.getAll().lines().filter(l -> l.contains("스케줄러 차례 실패")).count()).isEqualTo(1);
		assertThat(output).contains("스케줄러 다시 동작 (실패 5번 뒤 회복)").doesNotContain("ERROR");
	}

}
