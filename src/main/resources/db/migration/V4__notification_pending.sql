-- 6단계 수정 라운드 1: 알림을 바로 보내지 않고 "보낼 알림함"(PENDING)에 넣은 뒤 발송기가 보낸다
--  payload         : 원본 통보 JSON (보낼 때 메시지를 만든다)
--  next_attempt_at : 다음에 보내 볼 시각 (재시도 간격)
--  claimed_until   : 발송기 하나가 이 시각까지 이 알림을 맡음 (앱 2대가 같은 알림을 동시에 보내지 않게)
ALTER TABLE notification
    MODIFY COLUMN status VARCHAR(10) NOT NULL COMMENT 'PENDING / SENT / FAILED / SKIPPED',
    ADD COLUMN payload         TEXT        NULL COMMENT '원본 monitor.status-changed JSON' AFTER last_error,
    ADD COLUMN next_attempt_at DATETIME(6) NULL COMMENT 'PENDING일 때 다음 시도 시각' AFTER payload,
    ADD COLUMN claimed_until   DATETIME(6) NULL COMMENT '발송 중 맡은 기한' AFTER next_attempt_at,
    ADD KEY idx_notification_status_monitor (status, monitor_id, id);
