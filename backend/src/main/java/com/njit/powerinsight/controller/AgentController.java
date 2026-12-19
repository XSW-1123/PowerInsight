package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.dto.AgentChatRequest;
import com.njit.powerinsight.dto.AgentChatResponse;
import com.njit.powerinsight.service.AiAgentService;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.util.Map;

/**
 * 智能体控制器：对外暴露多 Agent 协作对话、图像识别、知识库检索能力。
 */
@RestController
@RequestMapping("/agent")
public class AgentController {

    private final AiAgentService aiAgentService;

    public AgentController(AiAgentService aiAgentService) {
        this.aiAgentService = aiAgentService;
    }

    /** 对话：真实用户令牌随调用透传，Agent 工具只能在用户权限范围内执行。 */
    @PostMapping("/chat")
    public Result<AgentChatResponse> chat(@RequestBody @Valid AgentChatRequest request,
                                          javax.servlet.http.HttpServletRequest httpRequest) {
        String authorization = httpRequest.getHeader("Authorization");
        return Result.success(aiAgentService.chat(request, authorization));
    }

    /** 高风险写操作人工审批：用户令牌继续透传，禁止代理服务越权批准。 */
    @PostMapping("/approvals/{approvalId}/approve")
    public Result<Map<String, Object>> approve(@PathVariable String approvalId,
                                               javax.servlet.http.HttpServletRequest httpRequest) {
        return Result.success(aiAgentService.decideApproval(
                approvalId, true, httpRequest.getHeader("Authorization")));
    }

    @PostMapping("/approvals/{approvalId}/reject")
    public Result<Map<String, Object>> reject(@PathVariable String approvalId,
                                              javax.servlet.http.HttpServletRequest httpRequest) {
        return Result.success(aiAgentService.decideApproval(
                approvalId, false, httpRequest.getHeader("Authorization")));
    }

    /** 图像缺陷/仪表读数识别。 */
    @PostMapping("/detect")
    public Result<Map<String, Object>> detect(@RequestBody Map<String, Object> body) {
        // 非字符串的 imageUrl 此前触发 ClassCastException → 500，这里统一归为参数错误
        String imageUrl = body.get("imageUrl") instanceof String ? (String) body.get("imageUrl") : null;
        if (!StringUtils.hasText(imageUrl)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "imageUrl 不能为空且必须为字符串");
        }
        String detectType = body.get("detectType") instanceof String ? (String) body.get("detectType") : "DEFECT";
        return Result.success(aiAgentService.detect(imageUrl, detectType));
    }

    /** 电力规程知识库检索。 */
    @PostMapping("/kb/search")
    public Result<Map<String, Object>> search(@RequestBody Map<String, Object> body) {
        String query = body.get("query") instanceof String ? (String) body.get("query") : null;
        if (!StringUtils.hasText(query)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "query 不能为空且必须为字符串");
        }
        return Result.success(aiAgentService.searchKnowledge(query));
    }

    /** 系统能力自检：核验大模型/视觉/OCR/向量检索/定时巡检/MCP 等能力的启用状态。 */
    @GetMapping("/diagnostics")
    public Result<Map<String, Object>> diagnostics(@RequestParam(defaultValue = "false") boolean probe) {
        return Result.success(aiAgentService.diagnostics(probe));
    }
}