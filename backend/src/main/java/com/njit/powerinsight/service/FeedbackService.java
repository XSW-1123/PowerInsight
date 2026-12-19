package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.PageParams;
import com.njit.powerinsight.entity.Feedback;
import com.njit.powerinsight.mapper.FeedbackMapper;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 试点反馈服务：提交 + 统计 + 分页查询（用户验证闭环）。
 */
@Service
public class FeedbackService extends ServiceImpl<FeedbackMapper, Feedback> {

    private static final Map<String, String> TYPE_CN = Map.of(
            "APPLY", "试用申请",
            "SUGGESTION", "改进建议",
            "ISSUE", "问题反馈",
            "PRAISE", "好评"
    );

    /** 提交一条反馈。 */
    public Feedback submit(Feedback feedback) {
        this.save(feedback);
        return feedback;
    }

    /** 分页查询（按时间倒序）。 */
    public Page<Feedback> pageFeedbacks(String type, long pageNum, long pageSize) {
        LambdaQueryWrapper<Feedback> wrapper = new LambdaQueryWrapper<>();
        if (type != null && !type.isBlank()) {
            wrapper.eq(Feedback::getType, type);
        }
        wrapper.orderByDesc(Feedback::getCreateTime);
        return this.page(new Page<>(PageParams.pageNum(pageNum), PageParams.pageSize(pageSize)), wrapper);
    }

    /**
     * 试点反馈统计：各类计数、平均满意度、总条数——「使用方反馈」的可量化证据。
     */
    public Map<String, Object> stats() {
        List<Feedback> all = this.list();
        Map<String, Long> byType = new HashMap<>();
        long satisfactionSum = 0;
        long satisfactionCount = 0;
        for (Feedback f : all) {
            String t = f.getType() == null ? "OTHER" : f.getType();
            byType.merge(t, 1L, Long::sum);
            if (f.getSatisfaction() != null) {
                satisfactionSum += f.getSatisfaction();
                satisfactionCount++;
            }
        }
        Map<String, Object> result = new HashMap<>();
        result.put("total", all.size());
        result.put("byType", byType);
        result.put("typeLabels", TYPE_CN);
        result.put("avgSatisfaction", satisfactionCount == 0 ? 0
                : Math.round(satisfactionSum * 100.0 / satisfactionCount) / 100.0);
        result.put("satisfactionSamples", satisfactionCount);
        return result;
    }
}