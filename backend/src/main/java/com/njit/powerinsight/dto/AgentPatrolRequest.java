package com.njit.powerinsight.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * AI 自主巡检归档请求：Agent 完成全站巡检后，把逐台执行结果
 * 归档为真实的巡检任务记录（执行人 = 巡检 Agent），缺陷反向关联任务 ID。
 */
@Data
public class AgentPatrolRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 巡检摘要（写入每条任务备注的统一前缀说明） */
    private String summary;

    private List<Item> items;

    @Data
    public static class Item implements Serializable {
        private static final long serialVersionUID = 1L;

        private Long deviceId;
        /** 本次分析的巡检照片地址 */
        private String photo;
        /** 关联缺陷编号（可空） */
        private String defectNo;
        /** 逐台结论，如「未发现明显缺陷」或「发现锈蚀，已登记 DF-xxx」 */
        private String result;
    }
}
