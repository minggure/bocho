package com.bocho.notifier;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.bocho.check.message.MonitorStatusChangedMessage;
import com.bocho.common.time.DbClock;
import com.bocho.notifier.NotificationStore.Kind;
import com.bocho.notifier.NotificationStore.MonitorTarget;
import com.bocho.notifier.NotificationStore.Pending;
import com.bocho.notifier.NotificationStore.Status;

import tools.jackson.databind.json.JsonMapper;

/**
 * 발송기: 1초마다 보낼 알림함을 보고, 모니터마다 맨 앞 알림 한 건씩 디스코드로 보낸다.
 * <ul>
 * <li>보내기는 알림마다 <b>가상 스레드</b>에서 → 한 모니터가 느리거나 재시도 중이어도 다른 모니터는 바로 나간다</li>
 * <li>실패하면 기다리지 않고 "다음 시도 시각"만 적어 두고 놓는다 → 그 시각이 되면 다시 고른다. 1시간(retry-window) 동안</li>
 * <li>같은 모니터는 맨 앞이 끝나야(SENT·FAILED) 다음 알림을 고른다 → 장애 → 복구 순서 유지</li>
 * <li>앱 2대: 알림을 보내기 전에 "맡기"(claim)를 해서 한 대만 보낸다. 맡은 앱이 죽으면 30초 뒤 다른 앱이(또는 재시작한 앱이) 이어서 보낸다</li>
 * </ul>
 * 기다리는 상태가 DB에 있으므로 앱을 껐다 켜도 재시도가 이어진다.
 * 맡은 기한·다음 시도 시각은 <b>DB 시계</b>({@link DbClock})로 정하고 비교한다 → 앱마다 시계가 어긋나도 중복 발송이 없다.
 */
@Component
class NotificationDispatcher implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

	/** 재시도 중 로그는 처음과 이 횟수마다만 (1시간 동안 30초마다 찍히지 않게) */
	private static final int LOG_EVERY = 10;

	private final NotificationStore store;

	private final DiscordMessages messages;

	private final DiscordSender sender;

	private final DeadLetterPublisher deadLetters;

	private final NotifierProperties properties;

	private final JsonMapper jsonMapper;

	private final DbClock dbClock;

	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

	private final Semaphore slots;

	NotificationDispatcher(NotificationStore store, DiscordMessages messages, DiscordSender sender,
			DeadLetterPublisher deadLetters, NotifierProperties properties, JsonMapper jsonMapper, DbClock dbClock) {
		this.store = store;
		this.messages = messages;
		this.sender = sender;
		this.deadLetters = deadLetters;
		this.properties = properties;
		this.jsonMapper = jsonMapper;
		this.dbClock = dbClock;
		this.slots = new Semaphore(Math.max(1, properties.maxConcurrentSends()));
	}

	@Scheduled(fixedDelayString = "${bocho.notifier.dispatch-interval-ms:1000}")
	void tick() {
		if (this.properties.enabled()) {
			dispatch();
		}
	}

	/** @return 이번에 보내기 시작한 알림 수 (보내기는 끝나기를 기다리지 않는다) */
	int dispatch() {
		int free = this.slots.availablePermits();
		if (free == 0) {
			return 0;
		}
		List<Pending> due;
		LocalDateTime now;
		try {
			now = now();
			due = this.store.findDue(now, free);
		}
		catch (RuntimeException ex) {
			log.warn("보낼 알림함을 읽지 못함 (다음 차례에 다시): {}", ex.toString());
			return 0;
		}
		int started = 0;
		for (Pending pending : due) {
			if (!this.slots.tryAcquire()) {
				break;
			}
			boolean claimed;
			try {
				claimed = this.store.claim(pending.id(), now, now.plus(this.properties.claimTimeout()));
			}
			catch (RuntimeException ex) {
				claimed = false;
				log.warn("알림 맡기 실패 (id={}): {}", pending.id(), ex.toString());
			}
			if (!claimed) {
				this.slots.release(); // 다른 앱이 맡음
				continue;
			}
			started++;
			this.executor.execute(() -> {
				try {
					deliver(pending);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt(); // 앱 종료 중: 맡은 기한이 지나면 다시 보낸다
				}
				catch (RuntimeException ex) {
					log.warn("알림 보내기 처리 오류 (id={}, 맡은 기한이 지나면 다시): {}", pending.id(), ex.toString());
				}
				finally {
					this.slots.release();
				}
			});
		}
		return started;
	}

	private void deliver(Pending pending) throws InterruptedException {
		long monitorId = pending.monitorId();
		Optional<MonitorTarget> monitor = this.store.findMonitor(monitorId);
		if (monitor.isEmpty()) {
			return; // 모니터와 함께 알림도 지워짐
		}
		if (monitor.get().webhookUrl() == null || monitor.get().webhookUrl().isBlank()) {
			this.store.markFinished(pending.id(), Status.SKIPPED, pending.attempts(), "Webhook 없음");
			log.info("알림 SKIPPED monitor {} {} (Webhook 없음)", monitorId, pending.kind());
			return;
		}
		MonitorStatusChangedMessage event = this.jsonMapper.readValue(pending.payload(),
				MonitorStatusChangedMessage.class);
		String json = (pending.kind() == Kind.DOWN) ? this.messages.down(event, monitor.get())
				: this.messages.recovery(event, monitor.get());
		DiscordSender.Attempt attempt = this.sender.attempt(monitor.get().webhookUrl(), json);
		int attempts = pending.attempts() + 1;
		switch (attempt.result()) {
			case SENT -> {
				this.store.markSent(pending.id(), attempts);
				log.info("알림 SENT monitor {} {} (시도 {}회)", monitorId, pending.kind(), attempts);
			}
			case GIVE_UP -> fail(pending, attempts, attempt);
			case RETRY -> {
				LocalDateTime now = now();
				LocalDateTime deadline = pending.createdAt().plus(this.properties.retryWindow());
				if (!now.isBefore(deadline)) {
					fail(pending, attempts, attempt);
					return;
				}
				Duration wait = (attempt.retryAfter() != null) ? attempt.retryAfter() : this.sender.backoff(attempts);
				LocalDateTime next = now.plus(wait);
				if (next.isAfter(deadline)) {
					next = deadline; // 기한에 맞춰 마지막으로 한 번 더
				}
				this.store.markRetry(pending.id(), attempts, attempt.error(), next);
				if (attempts == 1 || attempts % LOG_EVERY == 0) {
					log.warn("알림 보내기 실패, 다시 시도 예정 monitor {} {} (시도 {}회, {}): {}초 뒤, {}까지 계속", monitorId,
							pending.kind(), attempts, attempt.error(), wait.toMillis() / 1000.0,
							deadline.toLocalTime().withNano(0));
				}
			}
		}
	}

	private void fail(Pending pending, int attempts, DiscordSender.Attempt attempt) {
		this.store.markFinished(pending.id(), Status.FAILED, attempts, attempt.error());
		log.warn("알림 FAILED monitor {} {} (시도 {}회): {} → DLQ에 보관", pending.monitorId(), pending.kind(), attempts,
				attempt.error());
		this.deadLetters.publish(pending.monitorId(), pending.payload(), attempts, attempt.httpStatus(),
				attempt.error());
	}

	/** DB 시계의 지금 */
	private LocalDateTime now() {
		return this.dbClock.now();
	}

	@Override
	public void destroy() {
		this.executor.shutdownNow();
	}

}
