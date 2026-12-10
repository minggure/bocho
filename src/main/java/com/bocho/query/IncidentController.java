package com.bocho.query;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.bocho.common.error.ErrorResponse;
import com.bocho.common.web.PageResponse;
import com.bocho.query.dto.IncidentResponse;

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
public class IncidentController {

	private final MonitorQueryService queryService;

	IncidentController(MonitorQueryService queryService) {
		this.queryService = queryService;
	}

	@Operation(summary = "전체 장애 이력", description = "모든 모니터의 장애를 시작 최신순으로. status=OPEN이면 진행 중만, CLOSED면 끝난 것만.")
	@ApiResponse(responseCode = "200", description = "조회됨")
	@ApiResponse(responseCode = "400", description = "status가 OPEN/CLOSED가 아님, 페이지 범위 오류",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping("/api/incidents")
	public PageResponse<IncidentResponse> incidents(
			@Parameter(description = "OPEN = 진행 중만, CLOSED = 끝난 것만, 생략 = 전부", example = "OPEN") @RequestParam(
					required = false) String status,
			@Parameter(description = "페이지 번호 (0부터)", example = "0") @RequestParam(defaultValue = "0") @Min(value = 0,
					message = "0 이상이어야 합니다.") int page,
			@Parameter(description = "페이지 크기 (1~100)", example = "20") @RequestParam(defaultValue = "20") @Min(value = 1,
					message = "1 이상이어야 합니다.") @Max(value = 100, message = "100 이하여야 합니다.") int size) {
		return this.queryService.allIncidents(status, page, size);
	}

}
