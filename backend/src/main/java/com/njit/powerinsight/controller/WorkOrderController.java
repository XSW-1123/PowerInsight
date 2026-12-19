package com.njit.powerinsight.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.WorkOrder;
import com.njit.powerinsight.service.WorkOrderService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * 工单接口（对应功能模块 3 的后半段：维修工单流转、验收闭环）。
 */
@RestController
@RequestMapping("/work-order")
public class WorkOrderController {

    private final WorkOrderService workOrderService;
    private final com.njit.powerinsight.service.QualificationService qualificationService;

    public WorkOrderController(WorkOrderService workOrderService,
                               com.njit.powerinsight.service.QualificationService qualificationService) {
        this.workOrderService = workOrderService;
        this.qualificationService = qualificationService;
    }

    @GetMapping("/page")
    public Result<Page<WorkOrder>> page(@RequestParam(required = false) String status,
                                        @RequestParam(required = false) String assignee,
                                        @RequestParam(defaultValue = "1") long pageNum,
                                        @RequestParam(defaultValue = "10") long pageSize) {
        return Result.success(workOrderService.pageOrders(status, assignee, pageNum, pageSize));
    }

    @GetMapping("/{id}")
    public Result<WorkOrder> detail(@PathVariable Long id) {
        WorkOrder order = workOrderService.detail(id);
        if (order == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "工单不存在：" + id);
        }
        return Result.success(order);
    }

    /**
     * 由缺陷自动生成工单（供 AI 工单 Agent 通过 HTTP 工具调用）。
     */
    @PostMapping("/from-defect")
    public Result<WorkOrder> fromDefect(@RequestBody Map<String, Object> body) {
        Long defectId = parseId(body.get("defectId"), "defectId");
        Long deviceId = parseId(body.get("deviceId"), "deviceId");
        String title = asText(body.get("title"));
        String content = asText(body.get("content"));
        String assignee = asText(body.get("assignee"));
        String priority = asText(body.get("priority"));
        WorkOrder order = workOrderService.createFromDefect(
                defectId, deviceId, title, content, assignee, priority);
        return Result.success(order);
    }

    /** Map 取值的安全解析：类型不符时给出 400 而非 ClassCastException 的 500。 */
    private static Long parseId(Object value, String field) {
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value.toString());
        } catch (NumberFormatException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, field + " 必须是数字：" + value);
        }
    }

    private static String asText(Object value) {
        return value instanceof String ? (String) value : null;
    }

    @PostMapping("/assign/{id}")
    public Result<Void> assign(@PathVariable Long id, @RequestParam String assignee,
                               HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR");
        workOrderService.assign(id, assignee);
        return Result.success();
    }

    @PostMapping("/handle/{id}")
    public Result<Void> handle(@PathVariable Long id, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR", "REPAIRER");
        qualificationService.assertQualified(AuthContext.get(request), "HIGH_VOLTAGE");
        workOrderService.handle(id, currentName(request));
        return Result.success();
    }

    @PostMapping("/finish/{id}")
    public Result<Void> finish(@PathVariable Long id, @RequestParam String remark,
                               @RequestParam(required = false) String causeAnalysis,
                               @RequestParam(required = false) String spareParts,
                               HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR", "REPAIRER");
        qualificationService.assertQualified(AuthContext.get(request), "HIGH_VOLTAGE");
        workOrderService.finish(id, remark, causeAnalysis, spareParts, currentName(request));
        return Result.success();
    }

    private static String currentName(HttpServletRequest request) {
        com.njit.powerinsight.entity.User user = AuthContext.get(request);
        if (user == null || !org.springframework.util.StringUtils.hasText(user.getRealName())
                || "AGENT".equals(user.getRole())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "现场处置必须由实名人员本人办理");
        }
        return user.getRealName();
    }

    /** 验收闭环是管理职责，仅管理员可执行（与前端按钮的角色显隐一致）。 */
    @PostMapping("/accept/{id}")
    public Result<Void> accept(@PathVariable Long id,
                               @RequestParam(required = false) String acceptanceNote,
                               HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        workOrderService.accept(id, acceptanceNote);
        return Result.success();
    }
}