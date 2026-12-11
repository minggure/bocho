package com.bocho.connectivity;

import java.time.Instant;
import java.util.List;

/**
 * 지금의 끊김 감지 상태.
 *
 * @param status OK / LOST / DISABLED
 * @param since 이 상태가 된 시각 (DISABLED면 null)
 * @param referenceTargets 기준 대상 목록
 */
public record ConnectivitySnapshot(ConnectivityStatus status, Instant since, List<String> referenceTargets) {

	public boolean lost() {
		return this.status == ConnectivityStatus.LOST;
	}

}
