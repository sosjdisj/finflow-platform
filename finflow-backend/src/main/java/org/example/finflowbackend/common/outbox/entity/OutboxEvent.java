package org.example.finflowbackend.common.outbox.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 领域事件 Outbox（表 event_outbox）：一行 = 一个待投递事件。
 * 与业务数据同一本地事务落库；事务提交后尝试投递，失败由 OutboxRelayTask 重试。
 */
@Getter
@Setter
@TableName("event_outbox")
public class OutboxEvent {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_SENT = "SENT";
    public static final String STATUS_DEAD = "DEAD";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** DomainEvent.eventId，消费端幂等键。 */
    private String eventId;

    private String topic;

    /** Kafka key（业务 ID），同 key 事件串行投递。 */
    private String msgKey;

    /** 事件 JSON 全文。 */
    private String payload;

    private String traceparent;

    private String tracestate;

    private String status;

    /** 已重试次数（不含 afterCommit 首次投递）。 */
    private Integer retryCount;

    private LocalDateTime nextRetryAt;

    private String lastError;

    private LocalDateTime createdAt;

    private LocalDateTime sentAt;
}
