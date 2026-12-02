package org.example.finflowbackend.channel.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.example.finflowbackend.channel.api.ChannelErrorCode;
import org.example.finflowbackend.channel.entity.PaymentChannel;
import org.example.finflowbackend.channel.mapper.PaymentChannelMapper;
import org.example.finflowbackend.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;

/**
 * 渠道路由器（策略模式）：按支付方式在启用的渠道配置中匹配，返回对应渠道实现。
 * 新增渠道注册 Bean + 配置行即可，无需改本类。
 *
 * <p>选择规则（V45 起）：同一支付方式可配置多家渠道，先按 priority 取最低优先级的一层，
 * 再用最近受理成功率剔除不健康渠道（低于阈值），最后在同层内按 weight 加权随机。
 * 不按费率选（费率只用于清分），也没有失败自动切换——调用失败不跨渠道重试，避免重复扣款。</p>
 */
@Component
public class PaymentChannelRouter implements ChannelRouter {

    private static final int DEFAULT_PRIORITY = 100;
    private static final int DEFAULT_WEIGHT = 100;
    /** 受理成功率低于该值视为不健康，同层内跳过；整层都不健康时兜底保留，避免无渠道可用。 */
    private static final double MIN_HEALTHY_RATE = 0.5;

    private final PaymentChannelMapper channelMapper;
    private final Map<String, ChannelAdapter> channelsByCode;
    private final ChannelHealthTracker healthTracker;
    private final IntUnaryOperator randomInt;

    @Autowired
    public PaymentChannelRouter(PaymentChannelMapper channelMapper, List<ChannelAdapter> channels,
                                ChannelHealthTracker healthTracker) {
        this(channelMapper, channels, healthTracker, ThreadLocalRandom.current()::nextInt);
    }

    /** 随机源可注入，便于单测确定加权结果。 */
    PaymentChannelRouter(PaymentChannelMapper channelMapper, List<ChannelAdapter> channels,
                         ChannelHealthTracker healthTracker, IntUnaryOperator randomInt) {
        this.channelMapper = channelMapper;
        this.channelsByCode = channels.stream()
                .collect(Collectors.toUnmodifiableMap(ChannelAdapter::channelCode, Function.identity()));
        this.healthTracker = healthTracker;
        this.randomInt = randomInt;
    }

    /** 按支付方式路由；无启用的支持渠道抛 CHANNEL_NOT_FOUND。 */
    @Override
    public ChannelAdapter route(String paymentMethod) {
        List<Candidate> candidates = channelMapper.selectList(
                        Wrappers.<PaymentChannel>query().eq("enabled", true))
                .stream()
                .filter(config -> supports(config, paymentMethod))
                .map(this::toCandidate)
                .filter(Objects::nonNull)
                .toList();
        if (candidates.isEmpty()) {
            throw new BusinessException(ChannelErrorCode.CHANNEL_NOT_FOUND);
        }
        int priority = candidates.stream().mapToInt(Candidate::priority).min().orElse(DEFAULT_PRIORITY);
        List<Candidate> tier = candidates.stream().filter(c -> c.priority() == priority).toList();
        List<Candidate> healthy = tier.stream()
                .filter(c -> healthTracker.successRate(c.adapter().channelCode()) >= MIN_HEALTHY_RATE)
                .toList();
        return pickWeighted(healthy.isEmpty() ? tier : healthy);
    }

    /** 按权重累计区间取随机落点；权重全为 0 时按配置顺序取第一个。 */
    private ChannelAdapter pickWeighted(List<Candidate> candidates) {
        int total = candidates.stream().mapToInt(Candidate::weight).sum();
        if (total <= 0) {
            return candidates.get(0).adapter();
        }
        int target = randomInt.applyAsInt(total);
        int cursor = 0;
        for (Candidate candidate : candidates) {
            cursor += candidate.weight();
            if (target < cursor) {
                return candidate.adapter();
            }
        }
        return candidates.get(candidates.size() - 1).adapter();
    }

    private static boolean supports(PaymentChannel config, String paymentMethod) {
        String methods = config.getPaymentMethods();
        return methods != null && Arrays.stream(methods.split(","))
                .map(String::trim)
                .anyMatch(paymentMethod::equals);
    }

    /** 配置行映射为候选；声明了但没注册实现 Bean 的渠道直接忽略。 */
    private Candidate toCandidate(PaymentChannel config) {
        ChannelAdapter adapter = channelsByCode.get(config.getChannelCode());
        if (adapter == null) {
            return null;
        }
        int priority = config.getPriority() == null ? DEFAULT_PRIORITY : config.getPriority();
        int weight = config.getWeight() == null ? DEFAULT_WEIGHT : Math.max(config.getWeight(), 0);
        return new Candidate(adapter, priority, weight);
    }

    private record Candidate(ChannelAdapter adapter, int priority, int weight) {
    }
}
