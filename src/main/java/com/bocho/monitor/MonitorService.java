package com.bocho.monitor;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.bocho.common.web.PageResponse;
import com.bocho.monitor.dto.MonitorRequest;
import com.bocho.monitor.dto.MonitorResponse;

@Service
@Transactional(readOnly = true)
public class MonitorService {

	private final MonitorRepository monitorRepository;

	private final ApplicationEventPublisher eventPublisher;

	private final MonitorPauseHistory pauseHistory;

	public MonitorService(MonitorRepository monitorRepository, ApplicationEventPublisher eventPublisher,
			MonitorPauseHistory pauseHistory) {
		this.monitorRepository = monitorRepository;
		this.eventPublisher = eventPublisher;
		this.pauseHistory = pauseHistory;
	}

	@Transactional
	public MonitorResponse create(MonitorRequest request) {
		Monitor monitor = new Monitor(request.name(), request.type(), request.target(), request.intervalSeconds(),
				request.timeoutSecondsOrDefault(), request.expectedStatusMinOrDefault(),
				request.expectedStatusMaxOrDefault(), blankToNull(request.discordWebhookUrl()));
		Monitor saved = this.monitorRepository.save(monitor);
		// 등록 즉시 첫 체크 (스케줄 반영은 커밋 뒤에 일어남)
		this.eventPublisher.publishEvent(MonitorScheduleEvent.scheduleNow(saved));
		this.eventPublisher.publishEvent(new MonitorChangedEvent(saved.getId()));
		return MonitorResponse.from(saved);
	}

	/** 최신 등록순(id 내림차순) */
	public PageResponse<MonitorResponse> list(int page, int size) {
		Page<Monitor> monitors = this.monitorRepository
			.findAll(PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")));
		return PageResponse.of(monitors, MonitorResponse::from);
	}

	public MonitorResponse get(Long id) {
		return MonitorResponse.from(find(id));
	}

	/**
	 * 전체 수정. Webhook은 예외: 보내지 않으면(null) 기존 값 유지, 빈 문자열이면 삭제.
	 * Webhook이 새로 생기거나 다른 주소로 바뀌면 {@link MonitorWebhookAddedEvent} → 장애 중이면 "장애 진행 중" 알림 1건.
	 * 활성 모니터의 주기가 바뀌면 "지금 + 새 주기"로 스케줄을 다시 잡고, 그 외 수정은 스케줄을 유지한다.
	 */
	@Transactional
	public MonitorResponse update(Long id, MonitorRequest request) {
		Monitor monitor = find(id);
		int previousInterval = monitor.getIntervalSeconds();
		MonitorType previousType = monitor.getType();
		String previousTarget = monitor.getTarget();
		monitor.changeSettings(request.name(), request.type(), request.target(), request.intervalSeconds(),
				request.timeoutSecondsOrDefault(), request.expectedStatusMinOrDefault(),
				request.expectedStatusMaxOrDefault());
		if (request.discordWebhookUrl() != null) {
			String previousWebhook = monitor.getDiscordWebhookUrl();
			String newWebhook = blankToNull(request.discordWebhookUrl());
			monitor.changeDiscordWebhookUrl(newWebhook);
			if (newWebhook != null && !newWebhook.equals(previousWebhook)) {
				this.eventPublisher.publishEvent(new MonitorWebhookAddedEvent(id));
			}
		}
		if (monitor.isEnabled() && monitor.getIntervalSeconds() != previousInterval) {
			this.eventPublisher.publishEvent(MonitorScheduleEvent.reschedule(monitor));
		}
		if (monitor.getType() != previousType || !monitor.getTarget().equals(previousTarget)) {
			// 감시 대상이 바뀌면 옛 대상의 연속 실패 횟수는 의미가 없다
			this.eventPublisher.publishEvent(new MonitorJudgementResetEvent(id));
		}
		this.eventPublisher.publishEvent(new MonitorChangedEvent(id));
		return flushAndRespond(monitor);
	}

	@Transactional
	public void delete(Long id) {
		this.monitorRepository.delete(find(id));
		this.eventPublisher.publishEvent(MonitorScheduleEvent.remove(id));
		this.eventPublisher.publishEvent(new MonitorJudgementResetEvent(id));
		this.eventPublisher.publishEvent(new MonitorChangedEvent(id));
	}

	/** 활성 → 정지일 때만 정지 이력을 연다. 이미 정지 중이면 이력은 그대로 (새 행 없음) */
	@Transactional
	public MonitorResponse pause(Long id) {
		Monitor monitor = find(id);
		if (monitor.isEnabled()) {
			this.pauseHistory.open(id);
		}
		monitor.pause();
		this.eventPublisher.publishEvent(MonitorScheduleEvent.remove(id));
		this.eventPublisher.publishEvent(new MonitorJudgementResetEvent(id));
		this.eventPublisher.publishEvent(new MonitorChangedEvent(id));
		return flushAndRespond(monitor);
	}

	@Transactional
	public MonitorResponse resume(Long id) {
		Monitor monitor = find(id);
		// 정지 상태에서 재개할 때만 즉시 체크. 이미 활성이면 기존 스케줄 유지
		if (!monitor.isEnabled()) {
			monitor.resume();
			this.pauseHistory.close(id);
			this.eventPublisher.publishEvent(MonitorScheduleEvent.scheduleNow(monitor));
			this.eventPublisher.publishEvent(new MonitorJudgementResetEvent(id));
			this.eventPublisher.publishEvent(new MonitorChangedEvent(id));
		}
		return flushAndRespond(monitor);
	}

	private Monitor find(Long id) {
		return this.monitorRepository.findById(id).orElseThrow(() -> new MonitorNotFoundException(id));
	}

	/** updatedAt(@UpdateTimestamp)은 flush 때 채워지므로 응답 전에 flush */
	private MonitorResponse flushAndRespond(Monitor monitor) {
		this.monitorRepository.flush();
		return MonitorResponse.from(monitor);
	}

	private static String blankToNull(String value) {
		return (value == null || value.isBlank()) ? null : value;
	}

}
