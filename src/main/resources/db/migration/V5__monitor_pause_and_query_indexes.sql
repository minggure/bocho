-- 7단계 조회 API: 정지 이력 + 조회용 인덱스

-- 정지 이력. 정지(pause) 때 한 줄 열고, 재개(resume) 때 resumed_at을 채워 닫는다. resumed_at = NULL 이면 지금 정지 중
-- 가동률 계산에서 정지 기간을 빼려면 "언제부터 언제까지 정지였는지"가 필요하다 (monitor.enabled는 지금 상태만 안다)
CREATE TABLE monitor_pause (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    monitor_id BIGINT      NOT NULL,
    paused_at  DATETIME(6) NOT NULL,
    resumed_at DATETIME(6) NULL,
    -- 정지 중이면 1, 끝났으면 NULL. UNIQUE(monitor_id, is_open)로 "모니터당 열린 정지 최대 1개"를 DB가 보장 (incident와 같은 방법)
    is_open    TINYINT AS (IF(resumed_at IS NULL, 1, NULL)) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uk_monitor_pause_one_open (monitor_id, is_open),
    KEY idx_monitor_pause_monitor_paused (monitor_id, paused_at),
    CONSTRAINT fk_monitor_pause_monitor FOREIGN KEY (monitor_id) REFERENCES monitor (id) ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

-- 배포 시점에 이미 정지 중인 모니터: 언제 정지했는지 기록이 없으므로 마지막 수정 시각(updated_at)부터 정지로 본다.
-- 정지(pause)는 updated_at을 바꾸고, 상태 변경(결과처리기)은 updated_at을 바꾸지 않으므로 대개 정지한 시각과 같다.
-- 그 이전의 정지·재개 기간은 알 수 없다 (이력은 이번 배포부터 쌓인다)
INSERT INTO monitor_pause (monitor_id, paused_at)
SELECT id, updated_at FROM monitor WHERE enabled = FALSE;

-- 확인 기록: (모니터, 확인 시각) 인덱스를 성공 여부·응답 시간까지 담은 인덱스로 바꾼다.
-- 그래프(구간 평균)·실패만 보기·페이지 조회가 표(테이블)를 읽지 않고 인덱스만 읽고 끝난다(커버링 인덱스).
-- 앞부분이 (monitor_id, checked_at)로 같아서 옛 인덱스를 쓰던 조회·외래키도 그대로 이 인덱스를 쓴다
ALTER TABLE check_result
    ADD KEY idx_check_result_monitor_checked_cover (monitor_id, checked_at, success, response_time_ms),
    DROP KEY idx_check_result_monitor_checked;

-- 장애 이력: 전체 장애 목록(최신순)과 "기간과 겹치는 장애"(ended_at IS NULL OR ended_at > 기간 시작) 찾기용
ALTER TABLE incident
    ADD KEY idx_incident_started (started_at),
    ADD KEY idx_incident_ended (ended_at);
