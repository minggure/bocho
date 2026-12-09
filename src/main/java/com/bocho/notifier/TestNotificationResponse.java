package com.bocho.notifier;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "테스트 알림 결과")
public record TestNotificationResponse(
		@Schema(description = "SENT = 디스코드가 받음", example = "SENT") String status,
		@Schema(description = "디스코드 응답 코드", example = "204") Integer discordStatus) {

}
