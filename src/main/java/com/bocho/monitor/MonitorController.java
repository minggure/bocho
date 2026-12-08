package com.bocho.monitor;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.bocho.common.error.ErrorResponse;
import com.bocho.common.web.PageResponse;
import com.bocho.monitor.dto.MonitorRequest;
import com.bocho.monitor.dto.MonitorResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Tag(name = "모니터", description = "감시 대상 서버(모니터) 등록·조회·수정·삭제·일시정지")
@RestController
@RequestMapping("/api/monitors")
public class MonitorController {

	private final MonitorService monitorService;

	public MonitorController(MonitorService monitorService) {
		this.monitorService = monitorService;
	}

	@Operation(summary = "모니터 등록", description = "감시할 서버를 등록합니다. 등록 직후 상태는 UNKNOWN, 활성(enabled=true)입니다.")
	@ApiResponse(responseCode = "201", description = "등록됨. Location 헤더에 상세 주소")
	@ApiResponse(responseCode = "400", description = "입력 검사 실패",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@PostMapping
	public ResponseEntity<MonitorResponse> create(@Valid @RequestBody MonitorRequest request) {
		MonitorResponse response = this.monitorService.create(request);
		URI location = ServletUriComponentsBuilder.fromCurrentRequest()
			.path("/{id}")
			.buildAndExpand(response.id())
			.toUri();
		return ResponseEntity.created(location).body(response);
	}

	@Operation(summary = "모니터 목록", description = "최신 등록순으로 페이지 조회합니다.")
	@ApiResponse(responseCode = "200", description = "조회됨")
	@GetMapping
	public PageResponse<MonitorResponse> list(
			@Parameter(description = "페이지 번호 (0부터)", example = "0") @RequestParam(defaultValue = "0") @Min(value = 0,
					message = "0 이상이어야 합니다.") int page,
			@Parameter(description = "페이지 크기 (1~100)", example = "20") @RequestParam(defaultValue = "20") @Min(value = 1,
					message = "1 이상이어야 합니다.") @Max(value = 100, message = "100 이하여야 합니다.") int size) {
		return this.monitorService.list(page, size);
	}

	@Operation(summary = "모니터 상세")
	@ApiResponse(responseCode = "200", description = "조회됨")
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping("/{id}")
	public MonitorResponse get(@Parameter(description = "모니터 id", example = "1") @PathVariable Long id) {
		return this.monitorService.get(id);
	}

	@Operation(summary = "모니터 수정 (전체)",
			description = "모든 설정을 요청 값으로 바꿉니다. 단 discordWebhookUrl은 생략하면 기존 값 유지, 빈 문자열(\"\")이면 삭제합니다. status는 바꿀 수 없습니다.")
	@ApiResponse(responseCode = "200", description = "수정됨")
	@ApiResponse(responseCode = "400", description = "입력 검사 실패",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@PutMapping("/{id}")
	public MonitorResponse update(@Parameter(description = "모니터 id", example = "1") @PathVariable Long id,
			@Valid @RequestBody MonitorRequest request) {
		return this.monitorService.update(id, request);
	}

	@Operation(summary = "모니터 삭제", description = "모니터를 완전히 삭제합니다.")
	@ApiResponse(responseCode = "204", description = "삭제됨")
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@DeleteMapping("/{id}")
	public ResponseEntity<Void> delete(@Parameter(description = "모니터 id", example = "1") @PathVariable Long id) {
		this.monitorService.delete(id);
		return ResponseEntity.noContent().build();
	}

	@Operation(summary = "모니터 일시정지", description = "체크를 멈춥니다 (enabled=false). 이미 정지 상태여도 200입니다.")
	@ApiResponse(responseCode = "200", description = "정지됨")
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@PatchMapping("/{id}/pause")
	public MonitorResponse pause(@Parameter(description = "모니터 id", example = "1") @PathVariable Long id) {
		return this.monitorService.pause(id);
	}

	@Operation(summary = "모니터 재개", description = "체크를 다시 시작합니다 (enabled=true). 이미 활성 상태여도 200입니다.")
	@ApiResponse(responseCode = "200", description = "재개됨")
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@PatchMapping("/{id}/resume")
	public MonitorResponse resume(@Parameter(description = "모니터 id", example = "1") @PathVariable Long id) {
		return this.monitorService.resume(id);
	}

}
