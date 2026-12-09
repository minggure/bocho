package com.bocho.notifier;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.bocho.common.error.BusinessException;
import com.bocho.common.error.ErrorCode;
import com.bocho.monitor.MonitorNotFoundException;
import com.bocho.notifier.NotificationStore.Kind;
import com.bocho.notifier.NotificationStore.MonitorTarget;
import com.bocho.notifier.NotificationStore.Status;

/**
 * 테스트 알림: 모니터의 Webhook으로 "연결 확인" 메시지를 한 번 보낸다(재시도 없음). 결과는 알림 기록에도 남는다.
 */
@Service
public class TestNotificationService {

	private static final Logger log = LoggerFactory.getLogger(TestNotificationService.class);

	private final NotificationStore store;

	private final DiscordMessages messages;

	private final DiscordSender sender;

	TestNotificationService(NotificationStore store, DiscordMessages messages, DiscordSender sender) {
		this.store = store;
		this.messages = messages;
		this.sender = sender;
	}

	public TestNotificationResponse send(long monitorId) {
		MonitorTarget monitor = this.store.findMonitor(monitorId)
			.orElseThrow(() -> new MonitorNotFoundException(monitorId));
		if (monitor.webhookUrl() == null || monitor.webhookUrl().isBlank()) {
			throw new BusinessException(ErrorCode.NO_WEBHOOK, ErrorCode.NO_WEBHOOK.message());
		}
		DiscordSender.Attempt attempt;
		try {
			attempt = this.sender.attempt(monitor.webhookUrl(), this.messages.test(monitor));
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new BusinessException(ErrorCode.DISCORD_FAILED, "디스코드 전송이 중단되었습니다.");
		}
		String eventId = UUID.randomUUID().toString();
		if (attempt.result() == DiscordSender.Result.SENT) {
			this.store.recordFinal(eventId, monitorId, null, Kind.TEST, Status.SENT, 1, null);
			log.info("알림 SENT monitor {} TEST (시도 1회)", monitorId);
			return new TestNotificationResponse("SENT", attempt.httpStatus());
		}
		this.store.recordFinal(eventId, monitorId, null, Kind.TEST, Status.FAILED, 1, attempt.error());
		log.warn("알림 FAILED monitor {} TEST: {}", monitorId, attempt.error());
		String detail = (attempt.httpStatus() != null) ? "디스코드 응답 코드 " + attempt.httpStatus() : attempt.error();
		throw new BusinessException(ErrorCode.DISCORD_FAILED,
				ErrorCode.DISCORD_FAILED.message() + " (" + detail + "). Webhook 주소가 맞는지, 지워지지 않았는지 확인하세요.");
	}

}
