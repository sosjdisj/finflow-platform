package org.example.finflowbackend.common.outbox.service;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.example.finflowbackend.common.outbox.config.OutboxSettings;
import org.example.finflowbackend.common.outbox.entity.OutboxEvent;
import org.example.finflowbackend.common.trace.TracePropagation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Outbox 投递：把库里的事件按原样送回 Kafka，并推进状态。
 * afterCommit 用异步回调（不阻塞业务线程）；定时重投用同步等待（单条超时受 max.block 限制）。
 * 发送成功 / 失败都只更新 outbox 行，不抛出到业务线程。
 */
@Service
public class OutboxDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(OutboxDeliveryService.class);

    private final OutboxStore store;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxSettings settings;

    public OutboxDeliveryService(OutboxStore store, KafkaTemplate<String, String> kafkaTemplate,
                                 OutboxSettings settings) {
        this.store = store;
        this.kafkaTemplate = kafkaTemplate;
        this.settings = settings;
    }

    /** 事务提交后的首次投递：异步发送，避免 Kafka 故障拖慢业务响应。 */
    public void deliverAsync(Long outboxId) {
        OutboxEvent event = store.find(outboxId);
        if (!ready(event)) {
            return;
        }
        try {
            send(event).whenComplete((result, ex) -> {
                try {
                    if (ex == null) {
                        store.markSent(event.getId());
                    } else {
                        store.markFailed(event, errorMessage(ex));
                    }
                } catch (Exception e) {
                    // 回调线程里的库操作异常不能丢：保留 ERROR 日志，定时任务会按原状态重试
                    log.error("[Outbox] 更新投递状态失败: eventId={}", event.getEventId(), e);
                }
            });
        } catch (Exception e) {
            store.markFailed(event, errorMessage(e));
        }
    }

    /** 定时任务重投：同步等结果，返回本次是否成功（单条失败不抛出）。 */
    public boolean deliverNow(OutboxEvent event) {
        if (!ready(event)) {
            return false;
        }
        try {
            send(event).get(settings.sendTimeoutMs(), TimeUnit.MILLISECONDS);
            store.markSent(event.getId());
            log.info("[Outbox] 重投成功: eventId={}, topic={}", event.getEventId(), event.getTopic());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            store.markFailed(event, "投递线程被中断");
            return false;
        } catch (Exception e) {
            store.markFailed(event, errorMessage(e));
            return false;
        }
    }

    private boolean ready(OutboxEvent event) {
        return event != null
                && OutboxEvent.STATUS_PENDING.equals(event.getStatus())
                && !store.hasEarlierPending(event);
    }

    private CompletableFuture<SendResult<String, String>> send(OutboxEvent event) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(event.getTopic(), event.getMsgKey(), event.getPayload());
        addHeader(record, TracePropagation.TRACEPARENT, event.getTraceparent());
        addHeader(record, TracePropagation.TRACESTATE, event.getTracestate());
        log.info("领域事件投递中: topic={}, key={}, eventId={}", event.getTopic(), event.getMsgKey(),
                event.getEventId());
        return kafkaTemplate.send(record);
    }

    private void addHeader(ProducerRecord<String, String> record, String name, String value) {
        if (value != null && !value.isBlank()) {
            record.headers().add(name, value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private String errorMessage(Throwable ex) {
        Throwable cause = ex;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        return cause.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }
}
