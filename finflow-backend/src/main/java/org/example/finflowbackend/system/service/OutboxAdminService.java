package org.example.finflowbackend.system.service;

import org.example.finflowbackend.common.api.ErrorCode;
import org.example.finflowbackend.common.exception.BusinessException;
import org.example.finflowbackend.common.outbox.service.OutboxStore;
import org.example.finflowbackend.system.dto.OutboxDeadResponse;
import org.springframework.stereotype.Service;

import java.util.List;

/** Outbox 死信管理：重试耗尽的领域事件保留报文，由管理端确认后重新投递。 */
@Service
public class OutboxAdminService {

    private static final int DEAD_LIST_LIMIT = 100;

    private final OutboxStore outboxStore;

    public OutboxAdminService(OutboxStore outboxStore) {
        this.outboxStore = outboxStore;
    }

    public List<OutboxDeadResponse> listDead() {
        return outboxStore.listDead(DEAD_LIST_LIMIT).stream()
                .map(OutboxDeadResponse::from)
                .toList();
    }

    /** 重置为 PENDING，下一轮补偿任务会重新投递。 */
    public void requeue(Long id) {
        if (!outboxStore.requeueDead(id)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "死信事件不存在或已重投");
        }
    }
}
