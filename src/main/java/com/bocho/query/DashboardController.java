package com.bocho.query;

import java.nio.charset.StandardCharsets;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.bocho.query.dto.DashboardResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "조회", description = "대시보드·가동률·확인 기록·응답 시간 그래프·장애 이력 (읽기 전용)")
@RestController
public class DashboardController {

	static final String CACHE_HEADER = "X-Cache";

	private static final MediaType JSON_UTF8 = new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8);

	private final DashboardService dashboardService;

	DashboardController(DashboardService dashboardService) {
		this.dashboardService = dashboardService;
	}

	@Operation(summary = "대시보드", description = """
			전체 요약(UP/DOWN/UNKNOWN/정지 개수, 진행 중 장애 수, 못 보낸 알림 수)과 모니터 목록(상태, 마지막 확인, 24시간 가동률, 진행 중 장애).
			결과는 Redis에 최대 5초 캐시하지만, 상태가 바뀌거나 모니터를 등록·수정·삭제·정지·재개하면 캐시를 바로 지우므로 곧바로 반영됩니다.
			Redis가 멈춰도 DB에서 계산해 응답합니다. 응답 헤더 X-Cache: HIT(캐시) / MISS(DB 계산).""")
	@ApiResponse(responseCode = "200", description = "조회됨",
			headers = @Header(name = CACHE_HEADER, description = "HIT = 캐시에서, MISS = DB에서 계산"),
			content = @Content(mediaType = "application/json",
					schema = @Schema(implementation = DashboardResponse.class)))
	@GetMapping(path = "/api/dashboard", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<String> dashboard() {
		DashboardService.Result result = this.dashboardService.dashboard();
		return ResponseEntity.ok()
			.contentType(JSON_UTF8)
			.header(CACHE_HEADER, result.cacheHit() ? "HIT" : "MISS")
			.body(result.json());
	}

}
