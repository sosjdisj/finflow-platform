package org.example.finflowbackend.common.outbox.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutboxRetryPolicyTest {

    @Test
    void backoffDoublesAndCaps() {
        assertEquals(Duration.ofSeconds(10), OutboxRetryPolicy.backoff(1, 10, 600));
        assertEquals(Duration.ofSeconds(20), OutboxRetryPolicy.backoff(2, 10, 600));
        assertEquals(Duration.ofSeconds(40), OutboxRetryPolicy.backoff(3, 10, 600));
        assertEquals(Duration.ofSeconds(600), OutboxRetryPolicy.backoff(9, 10, 600));
    }

    @Test
    void exhaustedWhenReachingMaxRetries() {
        assertFalse(OutboxRetryPolicy.exhausted(2, 3));
        assertTrue(OutboxRetryPolicy.exhausted(3, 3));
    }
}
