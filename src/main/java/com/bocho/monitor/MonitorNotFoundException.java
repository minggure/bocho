package com.bocho.monitor;

import com.bocho.common.error.BusinessException;
import com.bocho.common.error.ErrorCode;

public class MonitorNotFoundException extends BusinessException {

	public MonitorNotFoundException(Long id) {
		super(ErrorCode.MONITOR_NOT_FOUND, "모니터를 찾을 수 없습니다. id=" + id);
	}

}
