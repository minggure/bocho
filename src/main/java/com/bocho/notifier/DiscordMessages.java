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

import tools.jackson.databind.json.JsonMapper;

/**
 * 디스코드에 보낼 메시지(JSON) 만들기. 내용은 embed(색 막대가 있는 카드) 하나.
 * <ul>
 * <li>장애: 빨강, 🔴 [장애] 이름 — 대상, 방식, 이유(한국어), 오류 설명, 발생 시각</li>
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
		List<Map<String, Object>> fields = new ArrayList<>();
		fields.add(field("대상", monitor.target(), false));
		fields.add(field("방식", monitor.type(), true));
		fields.add(field("이유", reason(event.failureReason()), true));
		if (event.errorMessage() != null && !event.errorMessage().isBlank()) {
			fields.add(field("오류 설명", cut(event.errorMessage(), 200), false));
		}
		fields.add(field("발생 시각", time(event.changedAt()), false));
		return json(embed("🔴 [장애] " + monitor.name(), RED, fields, event.changedAt()));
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
		return switch (reason) {
			case TIMEOUT -> "응답 시간 초과";
			case CONNECTION_REFUSED -> "연결 거부 (포트 닫힘)";
			case CONNECTION_FAILED -> "연결 실패 (네트워크 문제)";
			case DNS_FAILURE -> "도메인을 찾을 수 없음";
			case UNEXPECTED_STATUS -> "응답 코드 이상";
			case SSL_ERROR -> "인증서(HTTPS) 오류";
			case BLOCKED_ADDRESS -> "내부 주소 차단 (설정 확인 필요)";
			case PING_UNAVAILABLE -> "서버에서 ping을 쓸 수 없음";
			case UNKNOWN -> "알 수 없는 오류";
		};
	}

	/** 243 → "4분 3초", 3600 → "1시간", 0 → "0초" */
	static String duration(Long seconds) {
		if (seconds == null) {
			return "알 수 없음";
		}
		long h = seconds / 3600;
		long m = (seconds % 3600) / 60;
		long s = seconds % 60;
		StringBuilder text = new StringBuilder();
		if (h > 0) {
			text.append(h).append("시간 ");
		}
		if (m > 0) {
			text.append(m).append("분 ");
		}
		if (s > 0 || text.isEmpty()) {
			text.append(s).append("초");
		}
		return text.toString().trim();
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
