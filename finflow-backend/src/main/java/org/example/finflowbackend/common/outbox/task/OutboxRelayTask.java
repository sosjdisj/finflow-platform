package org.example.finflowbackend.common.outbox.task;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.example.finflowbackend.common.lock.RedisLockService;
import org.example.finflowbackend.common.outbox.entity.OutboxEvent;
import org.example.finflowbackend.common.outbox.mapper.OutboxEventMapper;
import org.example.finflowbackend.common.outbox.service.OutboxDeliveryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Outbox 补偿任务：扫描到期待投递事件并重投（afterCommit 首次投递失败、进程崩溃都由这里兜底）。
 * 多实例由 Redis 锁互斥（沿 WebhookRetryTask 写法）；同 topic + key 有更早待投递事件时跳过，
 * 保证同一实体的事件按登记顺序投递。重试间隔与死信阈值由 OutboxRetryPolicy 决定。
 */
@Component
public class OutboxRelayTask {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayTask.class);

    /** 每轮最多处理条数，避免 Kafka 故障时单轮阻塞过久。 */
    private static final int BATCH_LIMIT = 50;

    private final OutboxEventMapper mapper;
    private final OutboxDeliveryService deliveryService;
    private final RedisLockService lockService;

    public OutboxRelayTask(OutboxEventMapper mapper, OutboxDeliveryService deliveryService,
                           RedisLockService lockService) {
        this.mapper = mapper;
        this.deliveryService = deliveryService;
        this.lockService = lockService;
    }

    @Scheduled(fixedDelayString = "${finflow.outbox.scan-fixed-delay-ms:30000}")
    public void relayDue() {
        lockService.tryRun("outbox:relay:lock", Duration.ofMinutes(5), this::doRelay, () -> {
        });
    }

    /** 扫描入口（公开便于测试直调）。 */
    public int doRelay() {
        List<OutboxEvent> due = mapper.selectList(Wrappers.<OutboxEvent>query()
                .eq("status", OutboxEvent.STATUS_PENDING)
                .le("next_retry_at", LocalDateTime.now())
                .orderByAsc("created_at", "id")
                .last("LIMIT " + BATCH_LIMIT));
        if (due.isEmpty()) {
            return 0;
        }
        log.info("[Outbox] 补偿开始: 待投递 {} 条", due.size());
        int success = 0;
        for (OutboxEvent event : due) {
            try {
                // deliverNow 内部会检查同 key 是否还有更早的待投递事件，未轮到则跳过
                if (deliveryService.deliverNow(event)) {
                    success++;
                }
            } catch (Exception e) {
                // 单条异常不中断整批
                log.error("[Outbox] 单条重投异常: eventId={}", event.getEventId(), e);
            }
        }
        log.info("[Outbox] 补偿结束: 本轮 {} 条, 成功 {}", due.size(), success);
        return success;
    }
}
