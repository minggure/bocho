package com.bocho.query.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.bocho.monitor.MonitorStatus;
import com.bocho.monitor.MonitorType;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 대시보드 한 화면. Webhook 주소는 넣지 않는다 (등록 여부만).
 */
@Schema(description = "대시보드 (전체 요약 + 모니터 목록)")
public record DashboardResponse(
		@Schema(description = "이 응답을 계산한 시각. 캐시에서 온 응답이면 몇 초 전일 수 있다",
				example = "2026-12-10T14:03:21.512+09:00") OffsetDateTime generatedAt,
		Summary summary,
		@Schema(description = "모니터 목록 (id 순)") List<MonitorSummary> monitors) {

	@Schema(description = "전체 요약. up + down + unknown + paused = total (정지한 모니터는 상태와 상관없이 paused로만 센다)")
	public record Summary(
			@Schema(example = "20") int total,
			@Schema(description = "활성 중 UP", example = "18") int up,
			@Schema(description = "활성 중 DOWN", example = "1") int down,
			@Schema(description = "활성 중 아직 확인 전", example = "0") int unknown,
			@Schema(description = "일시정지", example = "1") int paused,
			@Schema(description = "진행 중 장애 수", example = "1") int openIncidents,
			@Schema(description = "끝내 보내지 못한 디스코드 알림 수(FAILED, 전체 기간)", example = "0") long failedNotifications) {
	}

	@Schema(description = "모니터 한 줄")
	public record MonitorSummary(
			@Schema(example = "1") long id,
			@Schema(example = "ERP 1호기") String name,
			@Schema(example = "HTTP") MonitorType type,
			@Schema(example = "http://10.0.0.11:8080/health") String target,
			@Schema(description = "UP / DOWN / UNKNOWN (정지 중이면 정지 직전 상태)", example = "UP") MonitorStatus status,
			@Schema(description = "일시정지 여부", example = "false") boolean paused,
			@Schema(description = "디스코드 Webhook 등록 여부 (주소는 내보내지 않음)", example = "true") boolean hasDiscordWebhook,
			@Schema(description = "마지막 확인 시각. 아직 없으면 null", example = "2026-12-10T14:03:20.104+09:00") OffsetDateTime lastCheckedAt,
			@Schema(description = "마지막 확인의 응답 시간(ms). 없으면 null", example = "42") Long lastResponseTimeMs,
			@Schema(description = "마지막 확인 성공 여부. 없으면 null", example = "true") Boolean lastCheckSuccess,
			@Schema(description = "최근 24시간 가동률(%). 감시한 시간이 없으면 null", example = "99.95") Double uptime24h,
			@Schema(description = "진행 중 장애의 시작 시각. 장애가 없으면 null", example = "2026-12-10T13:58:02.331+09:00") OffsetDateTime ongoingIncidentStartedAt) {
	}

}
