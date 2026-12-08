package com.bocho.monitor;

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

	public MonitorService(MonitorRepository monitorRepository) {
		this.monitorRepository = monitorRepository;
	}

	@Transactional
	public MonitorResponse create(MonitorRequest request) {
		Monitor monitor = new Monitor(request.name(), request.type(), request.target(), request.intervalSeconds(),
				request.timeoutSecondsOrDefault(), request.expectedStatusMinOrDefault(),
				request.expectedStatusMaxOrDefault(), blankToNull(request.discordWebhookUrl()));
		return MonitorResponse.from(this.monitorRepository.save(monitor));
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
	 */
	@Transactional
	public MonitorResponse update(Long id, MonitorRequest request) {
		Monitor monitor = find(id);
		monitor.changeSettings(request.name(), request.type(), request.target(), request.intervalSeconds(),
				request.timeoutSecondsOrDefault(), request.expectedStatusMinOrDefault(),
				request.expectedStatusMaxOrDefault());
		if (request.discordWebhookUrl() != null) {
			monitor.changeDiscordWebhookUrl(blankToNull(request.discordWebhookUrl()));
		}
		return flushAndRespond(monitor);
	}

	@Transactional
	public void delete(Long id) {
		this.monitorRepository.delete(find(id));
	}

	@Transactional
	public MonitorResponse pause(Long id) {
		Monitor monitor = find(id);
		monitor.pause();
		return flushAndRespond(monitor);
	}

	@Transactional
	public MonitorResponse resume(Long id) {
		Monitor monitor = find(id);
		monitor.resume();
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
