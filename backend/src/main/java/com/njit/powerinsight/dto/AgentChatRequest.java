package com.njit.powerinsight.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 智能体对话请求。
 */
@Data
public class AgentChatRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 会话 ID，用于多轮上下文（为空则由服务端生成） */
    private String sessionId;

    /** 用户自然语言指令，例如「帮我巡检一下1号干式变压器，看看有没有异常」 */
    @NotBlank(message = "指令内容不能为空")
    @Size(max = 2000, message = "指令内容不能超过 2000 字")
    private String message;

    /** 可选：指定设备 ID */
    private Long deviceId;

    /** 可选：本次指令关联的巡检照片地址（上传接口返回），供视觉识别 */
    private String imageUrl;

    /** 最近若干轮对话（role/content），供 AI 服务做多轮上下文补全 */
    private List<Map<String, String>> history;
}