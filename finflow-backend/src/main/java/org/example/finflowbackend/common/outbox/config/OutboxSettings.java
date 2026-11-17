package org.example.finflowbackend.common.outbox.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Outbox 投递参数（技术参数，不走配置中心）：
 * 插入后先延迟 initialDelay 秒才允许定时任务接手，避免和 afterCommit 首次投递并发；
 * 失败按 retryBaseSeconds 起指数退避，最长 retryMaxSeconds；达到 maxRetries 置死信。
 */
@Component
public class OutboxSettings {

    private final int initialDelaySeconds;
    private final int retryBaseSeconds;
    private final int retryMaxSeconds;
    private final int maxRetries;
    private final int sendTimeoutMs;

    public OutboxSettings(
            @Value("${finflow.outbox.initial-delay-seconds:60}") int initialDelaySeconds,
            @Value("${finflow.outbox.retry-base-seconds:10}") int retryBaseSeconds,
            @Value("${finflow.outbox.retry-max-seconds:600}") int retryMaxSeconds,
            @Value("${finflow.outbox.max-retries:10}") int maxRetries,
            @Value("${finflow.outbox.send-timeout-ms:5000}") int sendTimeoutMs) {
        this.initialDelaySeconds = initialDelaySeconds;
        this.retryBaseSeconds = retryBaseSeconds;
        this.retryMaxSeconds = retryMaxSeconds;
        this.maxRetries = maxRetries;
        this.sendTimeoutMs = sendTimeoutMs;
    }

    public int initialDelaySeconds() {
        return initialDelaySeconds;
    }

    public int retryBaseSeconds() {
        return retryBaseSeconds;
    }

    public int retryMaxSeconds() {
        return retryMaxSeconds;
    }

    public int maxRetries() {
        return maxRetries;
    }

    public int sendTimeoutMs() {
        return sendTimeoutMs;
    }
}
