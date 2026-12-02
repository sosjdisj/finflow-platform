package org.example.finflowbackend.channel.service;

import org.example.finflowbackend.channel.api.ChannelErrorCode;
import org.example.finflowbackend.channel.api.ChannelRequest;
import org.example.finflowbackend.channel.api.ChannelResult;
import org.example.finflowbackend.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 进程内渠道调用入口单测：路由结果 → 调用 → 成功率采集。
 * 采集口径与路由器一致：accepted 计成功，业务拒绝 / 异常计失败，路由失败不记样本。
 */
class LocalChannelOperationsTest {

    private final ChannelRouter router = mock(ChannelRouter.class);
    private final ChannelHealthTracker healthTracker = mock(ChannelHealthTracker.class);
    private final ChannelAdapter adapter = mock(ChannelAdapter.class);
    private final LocalChannelOperations operations = new LocalChannelOperations(router, healthTracker);
    private final ChannelRequest request =
            new ChannelRequest(1L, "P20261202000001", "M0001", null, 1000L, "ALIPAY", "测试订单", null);

    @Test
    void acceptedCallRecordedAsSuccess() {
        when(router.route("ALIPAY")).thenReturn(adapter);
        when(adapter.channelCode()).thenReturn("MOCK_WALLET");
        when(adapter.createPayment(request))
                .thenReturn(new ChannelResult("MOCK_WALLET", true, "C0001", "PROCESSING", "受理中"));

        ChannelResult result = operations.createPayment(request);

        assertEquals(true, result.accepted());
        verify(healthTracker).record("MOCK_WALLET", true);
    }

    @Test
    void rejectedCallRecordedAsFailure() {
        when(router.route("ALIPAY")).thenReturn(adapter);
        when(adapter.channelCode()).thenReturn("MOCK_WALLET");
        when(adapter.createPayment(request))
                .thenReturn(new ChannelResult("MOCK_WALLET", false, null, null, "渠道拒绝"));

        operations.createPayment(request);

        verify(healthTracker).record("MOCK_WALLET", false);
    }

    @Test
    void exceptionRecordedAsFailureAndRethrown() {
        when(router.route("ALIPAY")).thenReturn(adapter);
        when(adapter.channelCode()).thenReturn("MOCK_WALLET");
        when(adapter.createPayment(request)).thenThrow(new IllegalStateException("渠道不可达"));

        assertThrows(IllegalStateException.class, () -> operations.createPayment(request));

        verify(healthTracker).record("MOCK_WALLET", false);
    }

    @Test
    void routingFailureReturnsRejectedWithoutRecording() {
        when(router.route("ALIPAY")).thenThrow(new BusinessException(ChannelErrorCode.CHANNEL_NOT_FOUND));

        ChannelResult result = operations.createPayment(request);

        assertFalse(result.accepted());
        verifyNoInteractions(healthTracker);
    }
}
