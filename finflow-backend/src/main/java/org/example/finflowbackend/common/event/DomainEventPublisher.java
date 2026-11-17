package org.example.finflowbackend.common.event;

import org.example.finflowbackend.common.outbox.service.OutboxDeliveryService;
import org.example.finflowbackend.common.outbox.service.OutboxStore;
import org.example.finflowbackend.contract.DomainEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 领域事件发布器：统一事件出口（本地消息表模式）。
 * 事务内调用时，事件与业务数据同事务写入 event_outbox：事务回滚则事件一起回滚，
 * 事务提交后才尝试投递 Kafka。首次投递失败、进程崩溃都不会丢事件，
 * 由 OutboxRelayTask 按退避策略重投；消费端按 eventId 幂等，重投安全。
 */
@Component
public class DomainEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(DomainEventPublisher.class);

    private final OutboxStore outboxStore;
    private final OutboxDeliveryService deliveryService;

    public DomainEventPublisher(OutboxStore outboxStore, OutboxDeliveryService deliveryService) {
        this.outboxStore = outboxStore;
        this.deliveryService = deliveryService;
    }

    /** 事务内登记事件，提交后投递（无事务则登记后立即投递）。 */
    public void publish(String topic, String key, DomainEvent event) {
        Long outboxId = outboxStore.save(topic, key, event);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    tryDeliver(outboxId);
                }
            });
            return;
        }
        tryDeliver(outboxId);
    }

    /**
     * 提交后首次投递：异常不能抛回业务线程（事务已提交），失败留给定时任务补偿。
     */
    private void tryDeliver(Long outboxId) {
        try {
            deliveryService.deliverAsync(outboxId);
        } catch (Exception e) {
            log.warn("[Outbox] 提交后首次投递异常，等待定时补偿: outboxId={}", outboxId, e);
        }
    }
}
