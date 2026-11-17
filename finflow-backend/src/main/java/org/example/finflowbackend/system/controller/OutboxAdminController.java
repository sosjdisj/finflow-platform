package org.example.finflowbackend.system.controller;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.example.finflowbackend.audit.api.Audited;
import org.example.finflowbackend.common.api.ApiResponse;
import org.example.finflowbackend.system.dto.OutboxDeadResponse;
import org.example.finflowbackend.system.service.OutboxAdminService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 领域事件死信管理接口：重试耗尽后人工确认重投。 */
@RestController
@Tag(name = "事件投递")
@RequestMapping("/api/v1/system/outbox")
public class OutboxAdminController {

    private final OutboxAdminService outboxAdminService;

    public OutboxAdminController(OutboxAdminService outboxAdminService) {
        this.outboxAdminService = outboxAdminService;
    }

    @GetMapping("/dead")
    @PreAuthorize("hasAuthority('system:outbox:manage')")
    public ApiResponse<List<OutboxDeadResponse>> listDead() {
        return ApiResponse.ok(outboxAdminService.listDead());
    }

    @PostMapping("/dead/{id}/requeue")
    @PreAuthorize("hasAuthority('system:outbox:manage')")
    @Audited(action = "OUTBOX_REQUEUE", resourceType = "OUTBOX", resourceId = "#id")
    public ApiResponse<Void> requeue(@PathVariable Long id) {
        outboxAdminService.requeue(id);
        return ApiResponse.ok();
    }
}
