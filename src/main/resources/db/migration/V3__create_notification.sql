-- 6단계 알림: 디스코드로 보낸(또는 못 보낸) 알림 기록. event_id UNIQUE로 같은 통보를 두 번 보내지 않는다
CREATE TABLE notification (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    event_id    VARCHAR(36)  NOT NULL COMMENT 'monitor.status-changed의 eventId (테스트 알림은 새 UUID)',
    monitor_id  BIGINT       NOT NULL,
    incident_id BIGINT       NULL,
    kind        VARCHAR(10)  NOT NULL COMMENT 'DOWN / RECOVERY / TEST',
    status      VARCHAR(10)  NOT NULL COMMENT 'SENT / FAILED / SKIPPED',
    attempts    INT          NOT NULL COMMENT '디스코드에 보낸 횟수 (SKIPPED면 0)',
    last_error  VARCHAR(300) NULL COMMENT '실패·건너뜀 이유 (Webhook 토큰은 넣지 않음)',
    created_at  DATETIME(6)  NOT NULL,
    sent_at     DATETIME(6)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_notification_event_id (event_id),
    KEY idx_notification_monitor_created (monitor_id, created_at),
    CONSTRAINT fk_notification_monitor FOREIGN KEY (monitor_id) REFERENCES monitor (id) ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;
