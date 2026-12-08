package com.bocho.monitor;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface MonitorRepository extends JpaRepository<Monitor, Long> {

	/** 활성(enabled) 모니터 id 전체. 앱 시작 시 스케줄 재구성에 사용 */
	@Query("select m.id from Monitor m where m.enabled = true")
	List<Long> findEnabledIds();

}
