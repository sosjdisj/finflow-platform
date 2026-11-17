-- ============================================================
-- 事件 Outbox：领域事件与业务数据同事务落库，事务提交后再投递 Kafka；
-- Kafka 不可用 / 进程崩溃时由 OutboxRelayTask 按指数退避重投，超过最大次数置 DEAD。
-- 表放主库 finflow：backend / risk / notify / batch 共用同一实例与 database。
-- 消费端仍按 event_id 幂等（重投安全），因此本表只保证 at-least-once，不追求 exactly-once。
-- ============================================================

CREATE TABLE event_outbox
(
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    event_id      VARCHAR(64)     NOT NULL COMMENT '领域事件 ID（DomainEvent.eventId，消费端幂等键）',
    topic         VARCHAR(128)    NOT NULL COMMENT 'Kafka 主题',
    msg_key       VARCHAR(128)    NOT NULL COMMENT 'Kafka key（业务 ID，同 key 事件按顺序投递）',
    payload       JSON            NOT NULL COMMENT '事件 JSON 全文',
    traceparent   VARCHAR(128)    NULL COMMENT '发布时 W3C traceparent（重投时恢复同一链路）',
    tracestate    VARCHAR(512)    NULL COMMENT '发布时 W3C tracestate',
    status        VARCHAR(16)     NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING待投递/SENT已投递/DEAD死信',
    retry_count   INT             NOT NULL DEFAULT 0 COMMENT '已重试次数（不含 afterCommit 首次投递）',
    next_retry_at DATETIME        NOT NULL COMMENT '下次可投递时间（首次为插入后延迟，避免与 afterCommit 并发）',
    last_error    VARCHAR(512)    NULL COMMENT '最近一次失败原因',
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '事件登记时间',
    sent_at       DATETIME        NULL COMMENT '投递成功时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_outbox_event_id (event_id),
    KEY idx_event_outbox_due (status, next_retry_at),
    KEY idx_event_outbox_key (topic, msg_key, status, id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='领域事件 Outbox（本地事务内落库，提交后投递）';
