package org.example.finflowbackend.common.outbox.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.example.finflowbackend.common.outbox.config.OutboxSettings;
import org.example.finflowbackend.common.outbox.entity.OutboxEvent;
import org.example.finflowbackend.common.outbox.mapper.OutboxEventMapper;
import org.example.finflowbackend.common.trace.TracePropagation;
import org.example.finflowbackend.contract.DomainEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Outbox 持久化：事件登记 / 状态推进集中在这里。
 * <p>登记必须发生在业务事务内，才能与业务数据一起提交或一起回滚；
 * 状态推进统一用 status=PENDING 条件更新，避免重投并发时覆盖终态。</p>
 */
@Component
public class OutboxStore {

    private static final Logger log = LoggerFactory.getLogger(OutboxStore.class);
    private static final int MAX_ERROR_LENGTH = 500;

    private final OutboxEventMapper mapper;
    private final ObjectMapper objectMapper;
    private final TracePropagation tracePropagation;
    private final OutboxSettings settings;

    public OutboxStore(OutboxEventMapper mapper, ObjectMapper objectMapper,
                       TracePropagation tracePropagation, OutboxSettings settings) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.tracePropagation = tracePropagation;
        this.settings = settings;
    }

    /** 与业务同事务登记事件，返回 outbox 行 ID。 */
    public Long save(String topic, String key, DomainEvent event) {
        Map<String, String> trace = tracePropagation.captureHeaders();
        OutboxEvent row = new OutboxEvent();
        row.setEventId(event.eventId());
        row.setTopic(topic);
        row.setMsgKey(key);
        row.setPayload(objectMapper.writeValueAsString(event));
        row.setTraceparent(trace.get(TracePropagation.TRACEPARENT));
        row.setTracestate(trace.get(TracePropagation.TRACESTATE));
        row.setStatus(OutboxEvent.STATUS_PENDING);
        row.setRetryCount(0);
        row.setCreatedAt(LocalDateTime.now());
        // 首次投递由 afterCommit 立即发起；定时任务从该时间之后才接手，避免同一条被并发投递
        row.setNextRetryAt(LocalDateTime.now().plusSeconds(settings.initialDelaySeconds()));
        mapper.insert(row);
        return row.getId();
    }

    public OutboxEvent find(Long id) {
        return mapper.selectById(id);
    }

    /** 同 topic + key 是否还有更早的待投递事件（有则本事件必须等待，保证同实体事件有序）。 */
    public boolean hasEarlierPending(OutboxEvent event) {
        return mapper.selectCount(Wrappers.<OutboxEvent>lambdaQuery()
                .eq(OutboxEvent::getStatus, OutboxEvent.STATUS_PENDING)
                .eq(OutboxEvent::getTopic, event.getTopic())
                .eq(OutboxEvent::getMsgKey, event.getMsgKey())
                .lt(OutboxEvent::getId, event.getId())) > 0;
    }

    /**
     * 投递结果更新独立提交（REQUIRES_NEW）：afterCommit 阶段原事务资源仍绑定在线程上，
     * 若直接复用该连接，第一次同步回调里的 update 可能不会再次提交，导致状态丢失。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markSent(Long id) {
        mapper.update(null, Wrappers.<OutboxEvent>lambdaUpdate()
                .eq(OutboxEvent::getId, id)
                .eq(OutboxEvent::getStatus, OutboxEvent.STATUS_PENDING)
                .set(OutboxEvent::getStatus, OutboxEvent.STATUS_SENT)
                .set(OutboxEvent::getSentAt, LocalDateTime.now()));
    }

    /** 失败推进：累加重试次数并计算下次时间；达到上限置死信并留下 ERROR 日志供告警抓取。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(OutboxEvent event, String error) {
        int retryCount = event.getRetryCount() + 1;
        String message = truncate(error);
        var update = Wrappers.<OutboxEvent>lambdaUpdate()
                .eq(OutboxEvent::getId, event.getId())
                .eq(OutboxEvent::getStatus, OutboxEvent.STATUS_PENDING)
                .set(OutboxEvent::getRetryCount, retryCount)
                .set(OutboxEvent::getLastError, message);
        if (OutboxRetryPolicy.exhausted(retryCount, settings.maxRetries())) {
            update.set(OutboxEvent::getStatus, OutboxEvent.STATUS_DEAD);
            mapper.update(null, update);
            log.error("[Outbox] 事件重试耗尽进入死信: eventId={}, topic={}, retryCount={}, lastError={}",
                    event.getEventId(), event.getTopic(), retryCount, message);
            return;
        }
        LocalDateTime next = LocalDateTime.now().plus(OutboxRetryPolicy.backoff(
                retryCount, settings.retryBaseSeconds(), settings.retryMaxSeconds()));
        update.set(OutboxEvent::getNextRetryAt, next);
        mapper.update(null, update);
        log.warn("[Outbox] 事件投递失败，{} 后重试: eventId={}, retryCount={}, error={}",
                next, event.getEventId(), retryCount, message);
    }

    /** 死信列表（管理端重投入口使用）。 */
    public List<OutboxEvent> listDead(int limit) {
        return mapper.selectList(Wrappers.<OutboxEvent>query()
                .eq("status", OutboxEvent.STATUS_DEAD)
                .orderByDesc("created_at")
                .last("LIMIT " + limit));
    }

    /** 人工重投：重置重试次数与下次时间，重新进入自动重投流程。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean requeueDead(Long id) {
        return mapper.update(null, Wrappers.<OutboxEvent>lambdaUpdate()
                .eq(OutboxEvent::getId, id)
                .eq(OutboxEvent::getStatus, OutboxEvent.STATUS_DEAD)
                .set(OutboxEvent::getStatus, OutboxEvent.STATUS_PENDING)
                .set(OutboxEvent::getRetryCount, 0)
                .set(OutboxEvent::getNextRetryAt, LocalDateTime.now())
                .set(OutboxEvent::getLastError, null)) > 0;
    }

    private String truncate(String error) {
        if (error == null || error.length() <= MAX_ERROR_LENGTH) {
            return error;
        }
        return error.substring(0, MAX_ERROR_LENGTH);
    }
}
