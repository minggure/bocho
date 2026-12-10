package com.bocho.query;

import java.time.OffsetDateTime;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.bocho.common.error.ErrorResponse;
import com.bocho.common.web.PageResponse;
import com.bocho.query.dto.CheckResultResponse;
import com.bocho.query.dto.IncidentResponse;
import com.bocho.query.dto.ResponseTimesResponse;
import com.bocho.query.dto.UptimeResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Tag(name = "조회")
@RestController
@RequestMapping("/api/monitors/{id}")
public class MonitorHistoryController {

	private final MonitorQueryService queryService;

	MonitorHistoryController(MonitorQueryService queryService) {
		this.queryService = queryService;
	}

	@Operation(summary = "가동률 (24h / 7d / 30d)", description = """
			시간 기준 가동률 = (감시 시간 − 장애 시간) / 감시 시간.
			감시 시간 = 기간 − 정지 시간 − 등록 전 시간. 장애 시간 = 장애 이력(연속 3번 실패로 DOWN이 된 때부터 복구까지) 중 정지와 겹친 부분을 뺀 시간.
			감시 시간이 없으면(기간 내내 정지, 방금 등록) uptimePercent = null.""")
	@ApiResponse(responseCode = "200", description = "조회됨")
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping("/uptime")
	public UptimeResponse uptime(@Parameter(description = "모니터 id", example = "1") @PathVariable long id) {
		return this.queryService.uptime(id);
	}

	@Operation(summary = "확인 기록", description = """
			최신순 페이지. from ≤ 확인 시각 < to. 시각은 오프셋을 붙여 보냅니다(예: 2026-12-10T09:00:00+09:00).
			주소창에서는 + 를 %2B로 적어야 합니다(…from=2026-12-10T09:00:00%2B09:00). 확인 기록은 30일 보관.""")
	@ApiResponse(responseCode = "200", description = "조회됨")
	@ApiResponse(responseCode = "400", description = "페이지·날짜 형식 오류, from ≥ to",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping("/checks")
	public PageResponse<CheckResultResponse> checks(
			@Parameter(description = "모니터 id", example = "1") @PathVariable long id,
			@Parameter(description = "페이지 번호 (0부터)", example = "0") @RequestParam(defaultValue = "0") @Min(value = 0,
					message = "0 이상이어야 합니다.") int page,
			@Parameter(description = "페이지 크기 (1~100)", example = "20") @RequestParam(defaultValue = "20") @Min(value = 1,
					message = "1 이상이어야 합니다.") @Max(value = 100, message = "100 이하여야 합니다.") int size,
			@Parameter(description = "이 시각부터 (포함)", example = "2026-12-10T09:00:00+09:00") @RequestParam(
					required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
			@Parameter(description = "이 시각 전까지 (미포함)", example = "2026-12-10T18:00:00+09:00") @RequestParam(
					required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
			@Parameter(description = "true = 성공만, false = 실패만, 생략 = 전부", example = "false") @RequestParam(
					required = false) Boolean success) {
		return this.queryService.checks(id, page, size, from, to, success);
	}

	@Operation(summary = "응답 시간 그래프", description = """
			기간을 구간으로 묶어 구간마다 평균·최대 응답 시간(성공한 확인만), 확인 수, 실패 수를 돌려줍니다.
			구간: 24h = 5분(289개 안팎), 7d = 1시간(169개), 30d = 6시간(121개). 확인이 없던 구간도 checks=0으로 들어 있습니다.""")
	@ApiResponse(responseCode = "200", description = "조회됨")
	@ApiResponse(responseCode = "400", description = "range가 24h/7d/30d가 아님",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping("/response-times")
	public ResponseTimesResponse responseTimes(
			@Parameter(description = "모니터 id", example = "1") @PathVariable long id,
			@Parameter(description = "기간: 24h, 7d, 30d", example = "24h") @RequestParam(defaultValue = "24h") String range) {
		return this.queryService.responseTimes(id, range);
	}

	@Operation(summary = "모니터의 장애 이력", description = "시작 최신순 페이지. 진행 중 장애는 ongoing=true, 지속 시간은 지금까지.")
	@ApiResponse(responseCode = "200", description = "조회됨")
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping("/incidents")
	public PageResponse<IncidentResponse> incidents(
			@Parameter(description = "모니터 id", example = "1") @PathVariable long id,
			@Parameter(description = "페이지 번호 (0부터)", example = "0") @RequestParam(defaultValue = "0") @Min(value = 0,
					message = "0 이상이어야 합니다.") int page,
			@Parameter(description = "페이지 크기 (1~100)", example = "20") @RequestParam(defaultValue = "20") @Min(value = 1,
					message = "1 이상이어야 합니다.") @Max(value = 100, message = "100 이하여야 합니다.") int size) {
		return this.queryService.monitorIncidents(id, page, size);
	}

}
