package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.service.AiAgentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 规程知识库（RAG 资产可视化）：透传 AI 微服务的检索与统计能力。
 */
@RestController
@RequestMapping("/kb")
public class KbController {

    private final AiAgentService aiAgentService;

    public KbController(AiAgentService aiAgentService) {
        this.aiAgentService = aiAgentService;
    }

    /** 知识库统计：知识块数量与来源。 */
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        return Result.success(aiAgentService.kbStats());
    }

    /** 知识库检索：BM25 + 向量混合检索，返回最相关规程片段。 */
    @PostMapping("/search")
    @SuppressWarnings("unchecked")
    public Result<Map<String, Object>> search(@RequestBody Map<String, Object> body) {
        return Result.success(aiAgentService.searchKnowledge(String.valueOf(body.getOrDefault("query", ""))));
    }
}
