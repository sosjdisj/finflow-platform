package org.example.finflowbackend.channel.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 渠道受理成功率统计（动态路由用）：只保留最近 N 次调用结果，进程内内存实现。
 *
 * <p>口径是「渠道是否受理」：调用返回 accepted=true 记成功，业务拒绝、超时、异常都记失败。
 * 无样本（新渠道 / 进程刚重启）按 100% 处理，避免冷启动被误熔断。
 * 单进程内存、重启归零：本地单实例足够；要多实例共享成功率，替换本实现为 Redis / 表即可，
 * 路由侧只依赖 {@link #successRate(String)}，不需要改。</p>
 */
@Component
public class ChannelHealthTracker {

    /** 滑动窗口：最近多少次调用参与成功率计算。 */
    private static final int WINDOW_SIZE = 20;

    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    /** 记录一次渠道调用结果。 */
    public void record(String channelCode, boolean accepted) {
        windows.computeIfAbsent(channelCode, code -> new Window()).record(accepted);
    }

    /** 受理成功率（0~1）；无样本返回 1.0。 */
    public double successRate(String channelCode) {
        Window window = windows.get(channelCode);
        return window == null ? 1.0 : window.rate();
    }

    /** 定长环形窗口：O(1) 写入与读取，覆盖最旧样本。 */
    private static final class Window {

        private final boolean[] samples = new boolean[WINDOW_SIZE];
        private int cursor;
        private int total;
        private int accepted;

        synchronized void record(boolean ok) {
            if (total == WINDOW_SIZE) {
                if (samples[cursor]) {
                    accepted--;
                }
            } else {
                total++;
            }
            samples[cursor] = ok;
            if (ok) {
                accepted++;
            }
            cursor = (cursor + 1) % WINDOW_SIZE;
        }

        synchronized double rate() {
            return total == 0 ? 1.0 : (double) accepted / total;
        }
    }
}
