package com.bocho.notifier;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.bocho.common.error.ErrorResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "알림", description = "디스코드 알림")
@RestController
@RequestMapping("/api/monitors")
public class TestNotificationController {

	private final TestNotificationService service;

	TestNotificationController(TestNotificationService service) {
		this.service = service;
	}

	@Operation(summary = "테스트 알림 보내기",
			description = "모니터에 등록된 디스코드 Webhook으로 \"🔔 [테스트] {이름} — Bocho 알림 연결 확인\"을 바로 보냅니다(재시도 없음). "
					+ "Webhook이 맞게 등록됐는지 확인할 때 씁니다.")
	@ApiResponse(responseCode = "200", description = "디스코드가 받음")
	@ApiResponse(responseCode = "400", description = "Webhook이 등록돼 있지 않음 (NO_WEBHOOK)",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@ApiResponse(responseCode = "404", description = "없는 모니터",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@ApiResponse(responseCode = "502", description = "디스코드가 거절했거나 연결 실패 (DISCORD_FAILED, 디스코드 응답 코드 포함)",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@PostMapping("/{id}/test-notification")
	public TestNotificationResponse sendTest(
			@Parameter(description = "모니터 id", example = "1") @PathVariable Long id) {
		return this.service.send(id);
	}

}
