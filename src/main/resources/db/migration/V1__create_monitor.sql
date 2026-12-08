-- 감시 대상(모니터)
CREATE TABLE monitor (
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    name                VARCHAR(100) NOT NULL,
    type                VARCHAR(10)  NOT NULL COMMENT 'HTTP / TCP / PING',
    target              VARCHAR(500) NOT NULL COMMENT 'HTTP: URL, TCP: host:port, PING: host',
    interval_seconds    INT          NOT NULL COMMENT '체크 주기 30 ~ 86400초',
    timeout_seconds     INT          NOT NULL DEFAULT 5 COMMENT '1 ~ 30초, interval보다 작음',
    expected_status_min INT          NULL COMMENT 'HTTP만 사용',
    expected_status_max INT          NULL COMMENT 'HTTP만 사용',
    discord_webhook_url VARCHAR(500) NULL COMMENT '비우면 알림 없음',
    enabled             BOOLEAN      NOT NULL DEFAULT TRUE COMMENT 'false = 일시정지',
    status              VARCHAR(10)  NOT NULL DEFAULT 'UNKNOWN' COMMENT 'UNKNOWN / UP / DOWN',
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;
