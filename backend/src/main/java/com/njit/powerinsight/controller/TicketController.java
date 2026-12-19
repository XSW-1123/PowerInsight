package com.njit.powerinsight.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.Ticket;
import com.njit.powerinsight.service.AiAgentService;
import com.njit.powerinsight.service.FivePreventionChecker;
import com.njit.powerinsight.service.TicketService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 两票接口：工作票/操作票的拟票、五防校验、签发-许可-终结闭环。
 *
 * <p>对齐 GB 26860 / DL 408：严禁无票工作；票面四角色
 * （签发人/许可人/操作人/监护人）各司其职。
 */
@RestController
@RequestMapping("/ticket")
public class TicketController {

    private final TicketService ticketService;
    private final AiAgentService aiAgentService;
    private final com.njit.powerinsight.service.QualificationService qualificationService;

    public TicketController(TicketService ticketService, AiAgentService aiAgentService,
                            com.njit.powerinsight.service.QualificationService qualificationService) {
        this.ticketService = ticketService;
        this.aiAgentService = aiAgentService;
        this.qualificationService = qualificationService;
    }

    @GetMapping("/page")
    public Result<Page<Ticket>> page(@RequestParam(required = false) String ticketType,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(defaultValue = "1") long pageNum,
                                     @RequestParam(defaultValue = "10") long pageSize) {
        return Result.success(ticketService.pageTickets(ticketType, status, pageNum, pageSize));
    }

    @GetMapping("/{id}")
    public Result<Ticket> detail(@PathVariable Long id) {
        Ticket ticket = ticketService.getById(id);
        if (ticket == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "票不存在：" + id);
        }
        return Result.success(ticket);
    }

    /** 拟票（草稿）：人工或 AI 提交步骤，落库即完成首次五防校验。 */
    @PostMapping
    public Result<Ticket> create(@RequestBody Map<String, Object> body) {
        Ticket ticket = ticketService.createDraft(
                asText(body.get("ticketType")), parseId(body.get("deviceId"), "deviceId"),
                parseId(body.get("workOrderId"), "workOrderId"),
                asText(body.get("title")), asText(body.get("content")),
                asSteps(body.get("steps")), asText(body.get("operatorName")),
                asText(body.get("guardian")), parseTime(body.get("plannedStart")),
                parseTime(body.get("plannedEnd")), asText(body.get("noticeText")));
        return Result.success(ticket);
    }

    /** 五防预校验：对任意步骤序列即时反馈（拟票页边写边校）。 */
    @PostMapping("/check")
    public Result<List<FivePreventionChecker.CheckItem>> check(@RequestBody Map<String, Object> body) {
        return Result.success(ticketService.checkSteps(asSteps(body.get("steps"))));
    }

    /**
     * AI 拟票：调用 AI 微服务的操作票生成工具（RAG 规程 + 步骤模板），
     * 返回步骤草稿与本机五防复核结果；AI 服务不可用时抛业务异常由前端提示。
     */
    @PostMapping("/ai-draft")
    @SuppressWarnings("unchecked")
    public Result<Map<String, Object>> aiDraft(@RequestBody Map<String, Object> body) {
        Map<String, Object> result = aiAgentService.mcpInvoke("draft_operation_ticket", Map.of(
                "deviceType", asText(body.get("deviceType")) == null ? "" : asText(body.get("deviceType")),
                "task", asText(body.get("task")) == null ? asText(body.get("title")) : asText(body.get("task")),
                "deviceId", body.get("deviceId") == null ? "" : body.get("deviceId")));
        Object steps = result.get("steps");
        if (steps instanceof List) {
            result.put("fiveCheck", ticketService.checkSteps((List<String>) steps));
        }
        return Result.success(result);
    }

    /** 调用历史票：同一设备既往票面的步骤可复用（对齐「调用历史票」开票方式）。 */
    @GetMapping("/history")
    public Result<List<Ticket>> history(@RequestParam(required = false) Long deviceId,
                                        @RequestParam(required = false) String ticketType,
                                        @RequestParam(defaultValue = "5") int limit) {
        return Result.success(ticketService.history(deviceId, ticketType, limit));
    }

    /** 某工单关联的票面（工作票/安全措施操作票联动）。 */
    @GetMapping("/by-work-order/{workOrderId}")
    public Result<List<Ticket>> byWorkOrder(@PathVariable Long workOrderId) {
        return Result.success(ticketService.byWorkOrder(workOrderId));
    }

    /** 操作序列数字预演：逐步状态快照与风险定位，不产生任何遥控指令。 */
    @PostMapping("/rehearse")
    public Result<Map<String, Object>> rehearse(@RequestBody Map<String, Object> body) {
        return Result.success(ticketService.rehearse(asSteps(body.get("steps"))));
    }

    /** 现场逐项确认执行：操作人身份来自登录令牌，客户端不能冒名传参。 */
    @PostMapping("/confirm/{id}")
    public Result<Void> confirmStep(@PathVariable Long id, @RequestParam int index,
                                    HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR", "REPAIRER");
        qualificationService.assertQualified(AuthContext.get(request), "HIGH_VOLTAGE");
        qualificationService.assertQualified(AuthContext.get(request), "OPERATOR");
        ticketService.confirmStep(id, index, currentName(request));
        return Result.success();
    }

    /** 签发：管理职责，仅管理员；签名人取当前登录人。 */
    @PostMapping("/issue/{id}")
    public Result<Void> issue(@PathVariable Long id, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        qualificationService.assertQualified(AuthContext.get(request), "HIGH_VOLTAGE");
        qualificationService.assertQualified(AuthContext.get(request), "TICKET_ISSUER");
        ticketService.issue(id, currentName(request));
        return Result.success();
    }

    /** 许可开工：由另一名具备运维职责的人员执行，身份取自登录令牌。 */
    @PostMapping("/permit/{id}")
    public Result<Void> permit(@PathVariable Long id, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR");
        qualificationService.assertQualified(AuthContext.get(request), "HIGH_VOLTAGE");
        qualificationService.assertQualified(AuthContext.get(request), "TICKET_PERMITTER");
        ticketService.permit(id, currentName(request));
        return Result.success();
    }

    @PostMapping("/finish/{id}")
    public Result<Void> finish(@PathVariable Long id, @RequestParam String remark,
                               HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR", "REPAIRER");
        ticketService.finish(id, remark);
        return Result.success();
    }

    @PostMapping("/cancel/{id}")
    public Result<Void> cancel(@PathVariable Long id) {
        ticketService.cancel(id);
        return Result.success();
    }

    private static String currentName(HttpServletRequest request) {
        com.njit.powerinsight.entity.User user = AuthContext.get(request);
        if (user == null || !org.springframework.util.StringUtils.hasText(user.getRealName())
                || "AGENT".equals(user.getRole())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "安全作业必须由实名人员本人办理");
        }
        return user.getRealName();
    }

    private static Long parseId(Object value, String field) {
        if (value == null || "".equals(value.toString())) {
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

    @SuppressWarnings("unchecked")
    private static List<String> asSteps(Object value) {
        if (value instanceof List) {
            return ((List<Object>) value).stream().map(String::valueOf).toList();
        }
        return null;
    }

    private static LocalDateTime parseTime(Object value) {
        if (!(value instanceof String) || ((String) value).isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse((String) value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception e) {
            try {
                return LocalDateTime.parse((String) value);
            } catch (Exception e2) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "时间格式应为 yyyy-MM-dd HH:mm:ss：" + value);
            }
        }
    }
}
