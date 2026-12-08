package com.bocho.monitor;

/**
 * 모니터 변경으로 체크 스케줄을 바꿔야 할 때 {@link MonitorService}가 발행하는 이벤트.
 * 스케줄 쪽(com.bocho.schedule)이 DB 커밋 뒤에 받아서 Redis에 반영한다.
 * 모니터 패키지가 스케줄 패키지를 직접 알지 않도록 이벤트로 분리했다.
 */
public record MonitorScheduleEvent(Long monitorId, Action action, int intervalSeconds) {

	public enum Action {

		/** 지금 바로 체크하도록 추가 (등록, 재개) */
		SCHEDULE_NOW,

		/** 지금 + 주기로 다시 잡기 (주기 변경) */
		RESCHEDULE,

		/** 스케줄에서 제거 (정지, 삭제) */
		REMOVE

	}

	public static MonitorScheduleEvent scheduleNow(Monitor monitor) {
		return new MonitorScheduleEvent(monitor.getId(), Action.SCHEDULE_NOW, monitor.getIntervalSeconds());
	}

	public static MonitorScheduleEvent reschedule(Monitor monitor) {
		return new MonitorScheduleEvent(monitor.getId(), Action.RESCHEDULE, monitor.getIntervalSeconds());
	}

	public static MonitorScheduleEvent remove(Long monitorId) {
		return new MonitorScheduleEvent(monitorId, Action.REMOVE, 0);
	}

}
