-- 5단계 결과처리기: 마지막 확인·상태 변경 시각, 확인 기록, 장애 이력, 상태 변경 이벤트 아웃박스

ALTER TABLE monitor
    ADD COLUMN last_checked_at   DATETIME(6) NULL COMMENT '마지막 확인 결과의 확인 시각' AFTER status,
    ADD COLUMN status_changed_at DATETIME(6) NULL COMMENT '상태(UP/DOWN)가 마지막으로 바뀐 시각' AFTER last_checked_at;

-- 확인 기록 (30일 보관 후 삭제)
CREATE TABLE check_result (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    monitor_id       BIGINT       NOT NULL,
    request_id       VARCHAR(36)  NOT NULL COMMENT '지시서 UUID. 같은 보고서가 두 번 와도 한 번만 저장',
    success          BOOLEAN      NOT NULL,
    status_code      INT          NULL,
    response_time_ms BIGINT       NOT NULL,
    failure_reason   VARCHAR(30)  NULL,
    error_message    VARCHAR(200) NULL,
    scheduled_at     DATETIME(6)  NOT NULL,
    checked_at       DATETIME(6)  NOT NULL,
    created_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_check_result_request_id (request_id),
    KEY idx_check_result_monitor_checked (monitor_id, checked_at),
    KEY idx_check_result_checked (checked_at),
    CONSTRAINT fk_check_result_monitor FOREIGN KEY (monitor_id) REFERENCES monitor (id) ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

-- 장애 이력 (영구 보관). ended_at = NULL 이면 진행 중
CREATE TABLE incident (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    monitor_id      BIGINT       NOT NULL,
    started_at      DATETIME(6)  NOT NULL,
    ended_at        DATETIME(6)  NULL,
    failure_reason  VARCHAR(30)  NULL COMMENT '장애 시작 때의 실패 이유',
    error_message   VARCHAR(200) NULL,
    -- 진행 중이면 1, 끝났으면 NULL. UNIQUE(monitor_id, is_open)로 "모니터당 열린 장애 최대 1개"를 DB가 보장
    -- (NULL은 UNIQUE 비교에서 서로 다른 값으로 취급 → 끝난 장애는 여러 개 가능)
    is_open         TINYINT AS (IF(ended_at IS NULL, 1, NULL)) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uk_incident_one_open (monitor_id, is_open),
    KEY idx_incident_monitor_started (monitor_id, started_at),
    CONSTRAINT fk_incident_monitor FOREIGN KEY (monitor_id) REFERENCES monitor (id) ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

-- 아직 Kafka에 못 보낸 상태 변경 이벤트. 상태 변경과 같은 트랜잭션에 넣고, 보낸 뒤 지운다
CREATE TABLE status_event_outbox (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    event_id   VARCHAR(36) NOT NULL,
    monitor_id BIGINT      NOT NULL COMMENT 'Kafka 키. 모니터가 지워져도 이벤트는 보낸다(FK 없음)',
    payload    TEXT        NOT NULL COMMENT 'monitor.status-changed 메시지 JSON',
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;
