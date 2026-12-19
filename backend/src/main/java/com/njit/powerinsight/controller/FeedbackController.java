package com.njit.powerinsight.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.Feedback;
import com.njit.powerinsight.service.FeedbackService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.util.Map;

/**
 * 试点反馈接口（用户验证闭环）：提交反馈 + 管理员查看统计与明细。
 */
@RestController
@RequestMapping("/feedback")
public class FeedbackController {

    private final FeedbackService feedbackService;

    public FeedbackController(FeedbackService feedbackService) {
        this.feedbackService = feedbackService;
    }

    /** 提交反馈/试用申请（登录用户均可提交）。 */
    @PostMapping
    public Result<Feedback> submit(@RequestBody @Valid Feedback feedback) {
        return Result.success(feedbackService.submit(feedback));
    }

    /** 反馈明细分页（管理员）。 */
    @GetMapping("/page")
    public Result<Page<Feedback>> page(@RequestParam(required = false) String type,
                                       @RequestParam(defaultValue = "1") long pageNum,
                                       @RequestParam(defaultValue = "10") long pageSize,
                                       HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(feedbackService.pageFeedbacks(type, pageNum, pageSize));
    }

    /** 反馈统计（管理员）：各类计数 + 平均满意度。 */
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats(HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(feedbackService.stats());
    }
}