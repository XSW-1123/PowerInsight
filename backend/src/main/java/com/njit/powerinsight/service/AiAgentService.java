package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.dto.AgentChatRequest;
import com.njit.powerinsight.dto.AgentChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AI Agent 服务客户端：以 HTTP 方式调用 Python AI 微服务
 * （Agent 编排 + RAG + OCR + 缺陷识别均在该微服务中实现）。
 */
@Slf4j
@Service
public class AiAgentService {

    private final RestTemplate restTemplate;

    @Value("${ai.service.base-url}")
    private String aiServiceBaseUrl;

    @Value("${security.service-token}")
    private String serviceToken;

    public AiAgentService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    /** 智能体对话（真实用户令牌委托）。 */
    public AgentChatResponse chat(AgentChatRequest request, String authorization) {
        return post("/v1/agent/chat", request, AgentChatResponse.class, "对话", authorization);
    }

    /** 高风险工具审批：批准/拒绝均由 Python 原子消费，防止重复执行。 */
    public Map<String, Object> decideApproval(String approvalId, boolean approved, String authorization) {
        String decision = approved ? "approve" : "reject";
        return post("/v1/agent/approvals/" + approvalId + "/" + decision,
                Map.of(), Map.class, "Agent 审批", authorization);
    }

    /** 图像缺陷/仪表读数识别（缺陷识别 Agent 的底层能力）。 */
    public Map<String, Object> detect(String imageUrl, String detectType) {
        Map<String, Object> body = new HashMap<>();
        body.put("imageUrl", imageUrl);
        body.put("detectType", detectType);
        return post("/v1/detect", body, Map.class, "图像识别");
    }

    /** 电力规程知识库检索（诊断 Agent 的 RAG 能力）。 */
    public Map<String, Object> searchKnowledge(String query) {
        return post("/v1/kb/search", Map.of("query", query), Map.class, "知识库检索");
    }

    /** 知识库统计（知识块数量与来源，供知识库页展示）。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> kbStats() {
        try {
            return restTemplate.getForObject(aiServiceBaseUrl + "/v1/kb/stats", Map.class);
        } catch (RestClientException e) {
            log.error("调用 AI 知识库统计失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_UNAVAILABLE);
        }
    }

    /** 系统能力自检（透传 AI 微服务 /v1/diagnostics，供「系统诊断」页核验华为能力状态）。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> diagnostics(boolean probe) {
        try {
            return restTemplate.getForObject(
                    aiServiceBaseUrl + "/v1/diagnostics?probe=" + probe, Map.class);
        } catch (RestClientException e) {
            log.error("调用 AI 自检失败: {}", e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_UNAVAILABLE);
        }
    }

    /** 设备健康画像与预测性维护（透传 AI 微服务 /v1/predict/health）。 */
    public Map<String, Object> predictHealth(List<Map<String, Object>> items) {
        Map<String, Object> body = new HashMap<>();
        body.put("devices", items);
        return post("/v1/predict/health", body, Map.class, "健康预测");
    }

    /** 通用 MCP 工具调用（透传 AI 微服务 /v1/mcp/invoke，供两票 AI 拟票等场景复用）。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> mcpInvoke(String name, Map<String, Object> arguments) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("arguments", arguments);
        try {
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
            headers.setBearerAuth(serviceToken);
            org.springframework.http.HttpEntity<Map<String, Object>> entity =
                    new org.springframework.http.HttpEntity<>(body, headers);
            Map<String, Object> resp = restTemplate.exchange(aiServiceBaseUrl + "/v1/mcp/invoke",
                    org.springframework.http.HttpMethod.POST, entity, Map.class).getBody();
            if (resp == null || !Boolean.TRUE.equals(resp.get("ok"))) {
                throw new BusinessException(ResultCode.AI_SERVICE_UNAVAILABLE);
            }
            Object result = resp.get("result");
            return result instanceof Map ? (Map<String, Object>) result : new HashMap<>();
        } catch (RestClientException e) {
            log.error("调用 MCP 工具失败（{}）: {}", name, e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_UNAVAILABLE);
        }
    }

    /** 统一出口：RestTemplate 会对 Map/POJO 体自动设置 JSON 头并序列化。 */
    private <T> T post(String path, Object body, Class<T> type, String scene) {
        return post(path, body, type, scene, null);
    }

    private <T> T post(String path, Object body, Class<T> type, String scene, String authorization) {
        try {
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
            if (org.springframework.util.StringUtils.hasText(authorization)) {
                headers.set("Authorization", authorization);
            }
            org.springframework.http.HttpEntity<Object> entity = new org.springframework.http.HttpEntity<>(body, headers);
            return restTemplate.exchange(aiServiceBaseUrl + path,
                    org.springframework.http.HttpMethod.POST, entity, type).getBody();
        } catch (RestClientException e) {
            log.error("调用 AI 微服务失败（{}）: {}", scene, e.getMessage());
            throw new BusinessException(ResultCode.AI_SERVICE_UNAVAILABLE);
        }
    }
}