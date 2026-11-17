package org.example.finflowbackend.common.outbox.service;

import java.time.Duration;

/**
 * Outbox 重试策略：第 n 次重试失败后等待 base * 2^(n-1) 秒，封顶 max；
 * 累计重试次数达到 maxRetries 即死信（保留报文等待人工处理）。
 */
public final class OutboxRetryPolicy {

    private OutboxRetryPolicy() {
    }

    public static Duration backoff(int retryCount, long baseSeconds, long maxSeconds) {
        if (retryCount < 1) {
            throw new IllegalArgumentException("retryCount 必须 >= 1");
        }
        int shift = Math.min(retryCount - 1, 20);
        long delay = baseSeconds * (1L << shift);
        if (delay <= 0 || delay > maxSeconds) {
            delay = maxSeconds;
        }
        return Duration.ofSeconds(delay);
    }

    public static boolean exhausted(int retryCount, int maxRetries) {
        return retryCount >= maxRetries;
    }
}
