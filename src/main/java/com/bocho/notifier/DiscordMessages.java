package com.bocho.notifier;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.bocho.check.message.FailureReason;
import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.common.text.KoreanDuration;

import tools.jackson.databind.json.JsonMapper;

/**
 * 디스코드에 보낼 메시지(JSON) 만들기. 내용은 embed(색 막대가 있는 카드) 하나.
 * <ul>
 * <li>장애: 빨강, 🔴 [장애] 이름 — 대상, 방식, 이유(한국어), 발생 시각. 오류 원문(예: 자바 예외 이름)은 맨 아래 작은 글씨(footer)로만</li>
 * <li>장애 진행 중(장애 중에 Webhook을 새로 넣음): 🔴 [장애 진행 중] 이름 — 장애 시작 시각 + "알림 주소 등록 시점에 이미 장애 중"</li>
 * <li>복구: 초록, 🟢 [복구] 이름 — 대상, 장애 시간, 복구 시각</li>
 * <li>{@code allowed_mentions.parse = []}: 이름에 @everyone 같은 글자가 있어도 아무도 호출(멘션)되지 않는다</li>
 * <li>디스코드 글자 수 한도(제목 256, 항목 값 1024 등)를 넘지 않게 자른다</li>
 * </ul>
 */
@Component
class DiscordMessages {

	static final int RED = 0xE74C3C;

	static final int GREEN = 0x2ECC71;

	static final int BLUE = 0x3498DB;

	private static final DateTimeFormatter KOREAN_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	private final JsonMapper jsonMapper;

	private final NotifierProperties properties;

	private final Clock clock;

	DiscordMessages(JsonMapper jsonMapper, NotifierProperties properties, Clock clock) {
		this.jsonMapper = jsonMapper;
		this.properties = properties;
		this.clock = clock;
	}

	String down(MonitorStatusChangedMessage event, NotificationStore.MonitorTarget monitor) {
		boolean ongoing = event.webhookRegisteredAt() != null;
		List<Map<String, Object>> fields = new ArrayList<>();
		fields.add(field("대상", monitor.target(), false));
		fields.add(field("방식", monitor.type(), true));
		fields.add(field("이유", reason(event.failureReason()), true));
		if (ongoing) {
			fields.add(field("장애 시작 시각", time(event.changedAt()), false));
			fields.add(field("안내", "알림 주소를 등록할 때(" + time(event.webhookRegisteredAt())
					+ ") 이미 장애가 진행 중이었습니다. 복구되면 복구 알림이 옵니다.", false));
		}
		else {
			fields.add(field("발생 시각", time(event.changedAt()), false));
		}
		Map<String, Object> embed = embed((ongoing ? "🔴 [장애 진행 중] " : "🔴 [장애] ") + monitor.name(), RED, fields,
				event.changedAt());
		if (event.errorMessage() != null && !event.errorMessage().isBlank()) {
			// 원문(예: SocketTimeoutException: Connect timed out)은 개발자용 → 카드 맨 아래 작은 글씨로
			embed.put("footer", Map.of("text", "Bocho 서버 감시 · 원문: " + cut(event.errorMessage(), 200)));
		}
		return json(embed);
	}

	String recovery(MonitorStatusChangedMessage event, NotificationStore.MonitorTarget monitor) {
		List<Map<String, Object>> fields = new ArrayList<>();
		fields.add(field("대상", monitor.target(), false));
		fields.add(field("장애 시간", duration(event.downtimeSeconds()), true));
		fields.add(field("복구 시각", time(event.changedAt()), true));
		return json(embed("🟢 [복구] " + monitor.name(), GREEN, fields, event.changedAt()));
	}

	String test(NotificationStore.MonitorTarget monitor) {
		OffsetDateTime now = OffsetDateTime.now(this.clock);
		Map<String, Object> embed = embed("🔔 [테스트] " + monitor.name() + " — Bocho 알림 연결 확인", BLUE,
				List.of(field("대상", monitor.target(), false), field("보낸 시각", time(now), false)), now);
		return json(embed);
	}

	/** 실패 이유를 사람이 읽는 한국어로 */
	static String reason(FailureReason reason) {
		if (reason == null) {
			return "알 수 없음";
		}
		return reason.description();
	}

	/** 243 → "4분 3초", 3600 → "1시간", 0 → "0초" */
	static String duration(Long seconds) {
		return KoreanDuration.format(seconds);
	}

	private String time(OffsetDateTime time) {
		return (time == null) ? "알 수 없음"
				: time.atZoneSameInstant(this.clock.getZone()).format(KOREAN_TIME) + " (한국 시간)";
	}

	private Map<String, Object> embed(String title, int color, List<Map<String, Object>> fields,
			OffsetDateTime timestamp) {
		Map<String, Object> embed = new LinkedHashMap<>();
		embed.put("title", cut(title, 256));
		embed.put("color", color);
		embed.put("fields", fields);
		embed.put("footer", Map.of("text", "Bocho 서버 감시"));
		if (timestamp != null) {
			embed.put("timestamp", timestamp.toInstant().toString());
		}
		return embed;
	}

	private String json(Map<String, Object> embed) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("username", cut(this.properties.username(), 80));
		body.put("embeds", List.of(embed));
		body.put("allowed_mentions", Map.of("parse", List.of())); // 멘션 막기
		return this.jsonMapper.writeValueAsString(body);
	}

	private static Map<String, Object> field(String name, String value, boolean inline) {
		Map<String, Object> field = new LinkedHashMap<>();
		field.put("name", name);
		field.put("value", (value == null || value.isBlank()) ? "-" : cut(value, 1024));
		field.put("inline", inline);
		return field;
	}

	static String cut(String text, int max) {
		return (text.length() <= max) ? text : text.substring(0, max - 1) + "…";
	}

}
