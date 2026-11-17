package org.example.finflowbackend.common.event;

import org.example.finflowbackend.common.outbox.service.OutboxDeliveryService;
import org.example.finflowbackend.common.outbox.service.OutboxStore;
import org.example.finflowbackend.contract.DomainEvent;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 事件出口走 Outbox：事务内先落库，提交后才投递。
 */
class DomainEventPublisherTest {

    private final OutboxStore outboxStore = mock(OutboxStore.class);
    private final OutboxDeliveryService deliveryService = mock(OutboxDeliveryService.class);
    private final DomainEventPublisher publisher = new DomainEventPublisher(outboxStore, deliveryService);

    @Test
    void savesOutboxAndDeliversImmediatelyWithoutTransaction() {
        DomainEvent event = DomainEvent.of("payment.succeeded", Map.of("paymentId", "P001"));
        when(outboxStore.save("payment.succeeded", "P001", event)).thenReturn(7L);

        publisher.publish("payment.succeeded", "P001", event);

        verify(outboxStore).save("payment.succeeded", "P001", event);
        verify(deliveryService).deliverAsync(7L);
    }

    @Test
    void defersDeliveryUntilAfterCommitInsideTransaction() {
        DomainEvent event = DomainEvent.of("payment.succeeded", Map.of());
        when(outboxStore.save(any(), any(), any())).thenReturn(8L);
        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publish("payment.succeeded", "P001", event);
            // 事务内只登记，不投递
            verifyNoInteractions(deliveryService);

            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(deliveryService).deliverAsync(8L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void firstDeliveryFailureDoesNotBreakCommittedBusinessCall() {
        DomainEvent event = DomainEvent.of("payment.succeeded", Map.of());
        when(outboxStore.save(any(), any(), any())).thenReturn(9L);
        doThrow(new IllegalStateException("kafka down")).when(deliveryService).deliverAsync(9L);

        assertDoesNotThrow(() -> publisher.publish("payment.succeeded", "P001", event));
        // 事件已落库，定时补偿会接手
        verify(outboxStore).save("payment.succeeded", "P001", event);
    }
}
