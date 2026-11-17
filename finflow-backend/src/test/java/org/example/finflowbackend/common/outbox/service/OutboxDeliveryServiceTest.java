package org.example.finflowbackend.common.outbox.service;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.example.finflowbackend.common.outbox.config.OutboxSettings;
import org.example.finflowbackend.common.outbox.entity.OutboxEvent;
import org.example.finflowbackend.common.trace.TracePropagation;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxDeliveryServiceTest {

    private final OutboxStore store = mock(OutboxStore.class);
    private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
    private final OutboxSettings settings = new OutboxSettings(60, 10, 600, 3, 5000);
    private final OutboxDeliveryService service =
            new OutboxDeliveryService(store, kafkaTemplate, settings);

    @Test
    void reDeliversWithTraceHeadersAndMarksSent() throws Exception {
        OutboxEvent event = pendingEvent();
        when(store.hasEarlierPending(event)).thenReturn(false);
        when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any()))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        assertTrue(service.deliverNow(event));

        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(captor.capture());
        ProducerRecord<String, String> record = captor.getValue();
        assertArrayEquals("00-trace".getBytes(StandardCharsets.UTF_8),
                record.headers().lastHeader(TracePropagation.TRACEPARENT).value());
        verify(store).markSent(1L);
    }

    @Test
    void marksFailedWhenKafkaSendFails() {
        OutboxEvent event = pendingEvent();
        when(store.hasEarlierPending(event)).thenReturn(false);
        when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("kafka down")));

        assertFalse(service.deliverNow(event));
        verify(store).markFailed(eq(event), contains("kafka down"));
    }

    @Test
    void skipsWhenEarlierEventOfSameKeyIsPending() {
        OutboxEvent event = pendingEvent();
        when(store.hasEarlierPending(event)).thenReturn(true);

        assertFalse(service.deliverNow(event));
        verify(kafkaTemplate, never()).send(ArgumentMatchers.<ProducerRecord<String, String>>any());
    }

    private OutboxEvent pendingEvent() {
        OutboxEvent event = new OutboxEvent();
        event.setId(1L);
        event.setEventId("evt-1");
        event.setTopic("payment.succeeded");
        event.setMsgKey("P001");
        event.setPayload("{\"eventId\":\"evt-1\"}");
        event.setTraceparent("00-trace");
        event.setStatus(OutboxEvent.STATUS_PENDING);
        event.setRetryCount(0);
        return event;
    }
}
