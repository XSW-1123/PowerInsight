package com.njit.powerinsight.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 智能体对话响应。
 */
@Data
public class AgentChatResponse implements Serializable {

    private static final long serialVersionUID = 1L;

    private String sessionId;

    /** 最终回复文本 */
    private String answer;

    /** 参与本次任务的 Agent 名称列表（体现多 Agent 协作） */
    private List<String> agentsInvolved;

    /** ReAct 思考-行动轨迹 */
    private List<Map<String, Object>> trace;

    /** 若产生了缺陷/工单，返回其编号 */
    private String defectNo;

    private String workOrderNo;

    /** 运行模式：llm（真实模型自主工具调用）/ workflow（离线确定性工作流） */
    private String mode;

    private String executionMode;
    private String authMode;
    private String runId;
    private String taskStatus;
    private Map<String, Object> pendingApproval;
    private Long runMs;
    private String imageUrl;
}