package org.example.finflowbackend.channel.service;

import org.example.finflowbackend.channel.api.ChannelErrorCode;
import org.example.finflowbackend.channel.config.RemoteChannelProperties;
import org.example.finflowbackend.channel.entity.PaymentChannel;
import org.example.finflowbackend.channel.mapper.PaymentChannelMapper;
import org.example.finflowbackend.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 渠道路由器单测：支付方式 → 渠道映射、优先级分层、成功率熔断、权重随机。
 * 路由只读 channelCode()，此处用远程渠道实例（不做实际 HTTP 调用）。
 */
class PaymentChannelRouterTest {

    private final PaymentChannelMapper channelMapper = mock(PaymentChannelMapper.class);
    private final PaymentTransactionService transactionService = mock(PaymentTransactionService.class);
    private final RemoteChannelProperties properties =
            new RemoteChannelProperties("http://127.0.0.1:1", "test-secret", 500, 500);
    private final ChannelSignatureService signatureService = new ChannelSignatureService(properties);
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final ChannelHealthTracker healthTracker = new ChannelHealthTracker();

    private final PaymentChannelRouter router = router(healthTracker, bound -> 0);

    @Test
    void routesEachPaymentMethodToItsChannel() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel("MOCK_WALLET", "ALIPAY,WECHAT", 100, 100),
                channel("MOCK_BANK", "BANK_CARD", 100, 100),
                channel("MOCK_CARD", "QUICK_CARD", 100, 100)));

        assertEquals("MOCK_WALLET", router.route("ALIPAY").channelCode());
        assertEquals("MOCK_WALLET", router.route("WECHAT").channelCode());
        assertEquals("MOCK_BANK", router.route("BANK_CARD").channelCode());
        assertEquals("MOCK_CARD", router.route("QUICK_CARD").channelCode());
    }

    @Test
    void noEnabledChannelRejected() {
        // enabled 过滤在 SQL 中完成（eq enabled=true），mock 返回空列表即代表无启用渠道
        when(channelMapper.selectList(any())).thenReturn(List.of());

        BusinessException error = assertThrows(BusinessException.class, () -> router.route("ALIPAY"));

        assertEquals(ChannelErrorCode.CHANNEL_NOT_FOUND, error.getErrorCode());
    }

    @Test
    void unknownPaymentMethodRejected() {
        when(channelMapper.selectList(any()))
                .thenReturn(List.of(channel("MOCK_WALLET", "ALIPAY", 100, 100)));

        BusinessException error = assertThrows(BusinessException.class, () -> router.route("UNIONPAY"));

        assertEquals(ChannelErrorCode.CHANNEL_NOT_FOUND, error.getErrorCode());
    }

    @Test
    void lowerPriorityTierWins() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel("MOCK_WALLET", "ALIPAY", 100, 100),
                channel("MOCK_BANK", "ALIPAY", 10, 1)));

        assertEquals("MOCK_BANK", router.route("ALIPAY").channelCode());
    }

    @Test
    void samePriorityUsesWeight() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel("MOCK_WALLET", "ALIPAY", 100, 0),
                channel("MOCK_BANK", "ALIPAY", 100, 100)));

        // 权重 0 不参与，随机落点必然落在权重 100 的渠道上
        assertEquals("MOCK_BANK", router.route("ALIPAY").channelCode());
    }

    @Test
    void weightedPickFollowsRandomBound() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel("MOCK_WALLET", "ALIPAY", 100, 1),
                channel("MOCK_BANK", "ALIPAY", 100, 3)));

        // 累计区间：WALLET [0,1)、BANK [1,4)
        assertEquals("MOCK_WALLET", router(healthTracker, bound -> 0).route("ALIPAY").channelCode());
        assertEquals("MOCK_BANK", router(healthTracker, bound -> 2).route("ALIPAY").channelCode());
    }

    @Test
    void unhealthyChannelSkippedWithinTier() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel("MOCK_WALLET", "ALIPAY", 100, 100),
                channel("MOCK_BANK", "ALIPAY", 100, 100)));
        for (int i = 0; i < 20; i++) {
            healthTracker.record("MOCK_WALLET", false);
        }

        assertEquals("MOCK_BANK", router.route("ALIPAY").channelCode());
    }

    @Test
    void allUnhealthyTierStillRoutes() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel("MOCK_WALLET", "ALIPAY", 100, 100),
                channel("MOCK_BANK", "ALIPAY", 100, 100)));
        for (int i = 0; i < 20; i++) {
            healthTracker.record("MOCK_WALLET", false);
            healthTracker.record("MOCK_BANK", false);
        }

        // 整层不健康时兜底保留，不能因为熔断把支付打到无渠道可用的死路
        assertEquals("MOCK_WALLET", router.route("ALIPAY").channelCode());
    }

    private PaymentChannelRouter router(ChannelHealthTracker tracker, IntUnaryOperator randomInt) {
        return new PaymentChannelRouter(channelMapper, List.<ChannelAdapter>of(
                new RemoteWallet(properties, signatureService, transactionService, objectMapper),
                new RemoteBank(properties, signatureService, transactionService, objectMapper),
                new RemoteCard(properties, signatureService, transactionService, objectMapper)),
                tracker, randomInt);
    }

    private PaymentChannel channel(String code, String paymentMethods, int priority, int weight) {
        PaymentChannel config = new PaymentChannel();
        config.setChannelCode(code);
        config.setPaymentMethods(paymentMethods);
        config.setPriority(priority);
        config.setWeight(weight);
        config.setEnabled(true);
        return config;
    }
}
