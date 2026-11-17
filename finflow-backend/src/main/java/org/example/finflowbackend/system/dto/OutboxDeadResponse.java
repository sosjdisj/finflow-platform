package org.example.finflowbackend.system.dto;

import org.example.finflowbackend.common.outbox.entity.OutboxEvent;

import java.time.LocalDateTime;

/** 死信事件响应（重投入口列表）。 */
public record OutboxDeadResponse(Long id, String eventId, String topic, String msgKey,
                                 Integer retryCount, String lastError, LocalDateTime createdAt) {

    public static OutboxDeadResponse from(OutboxEvent event) {
        return new OutboxDeadResponse(event.getId(), event.getEventId(), event.getTopic(),
                event.getMsgKey(), event.getRetryCount(), event.getLastError(), event.getCreatedAt());
    }
}
