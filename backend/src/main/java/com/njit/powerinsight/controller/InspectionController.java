package com.njit.powerinsight.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.dto.InspectionFinishRequest;
import com.njit.powerinsight.entity.InspectionTask;
import com.njit.powerinsight.service.InspectionTaskService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;

/**
 * 巡检任务接口（对应功能模块 3 的前半段：计划派发、现场打卡）。
 *
 * <p>角色矩阵（与真实运维班组分工一致）：
 * 计划派发/改派为班长或管理员职责；打卡与完成由巡检员执行；
 * AI 微服务以 AGENT 服务身份归档巡检结果。
 */
@RestController
@RequestMapping("/inspection")
public class InspectionController {

    private final InspectionTaskService inspectionTaskService;
    private final com.njit.powerinsight.service.QualificationService qualificationService;

    public InspectionController(InspectionTaskService inspectionTaskService,
                                com.njit.powerinsight.service.QualificationService qualificationService) {
        this.inspectionTaskService = inspectionTaskService;
        this.qualificationService = qualificationService;
    }

    @GetMapping("/page")
    public Result<Page<InspectionTask>> page(@RequestParam(required = false) String status,
                                             @RequestParam(required = false) String assignee,
                                             @RequestParam(defaultValue = "1") long pageNum,
                                             @RequestParam(defaultValue = "10") long pageSize) {
        return Result.success(inspectionTaskService.pageTasks(status, assignee, pageNum, pageSize));
    }

    /** 一键自动派发巡检计划。 */
    @PostMapping("/auto-dispatch")
    public Result<Map<String, Object>> autoDispatch(HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR", "AGENT");
        int count = inspectionTaskService.autoDispatch();
        Map<String, Object> map = new HashMap<>();
        map.put("generated", count);
        map.put("message", count > 0 ? "已自动派发 " + count + " 条巡检任务" : "暂无到期设备，无需派发");
        return Result.success(map);
    }

    /** AI 自主巡检归档：Agent 全站巡检结果写入真实巡检任务（执行人 = 巡检 Agent）。 */
    @PostMapping("/agent-patrol")
    public Result<Map<String, Object>> agentPatrol(@RequestBody com.njit.powerinsight.dto.AgentPatrolRequest body,
                                                  HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "AGENT");
        int count = inspectionTaskService.saveAgentPatrol(body);
        Map<String, Object> map = new HashMap<>();
        map.put("archived", count);
        map.put("message", "AI 巡检结果已归档 " + count + " 条巡检任务");
        return Result.success(map);
    }

    /** 指派/改派执行人（班长职责，未开始执行的任务）。 */
    @PostMapping("/{id}/assign")
    public Result<Void> assign(@PathVariable Long id, @RequestParam String assignee,
                               HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR");
        inspectionTaskService.assign(id, assignee);
        return Result.success();
    }

    /** 现场打卡（开始执行）。 */
    @PostMapping("/{id}/start")
    public Result<Void> start(@PathVariable Long id, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR", "REPAIRER");
        qualificationService.assertQualified(AuthContext.get(request), "HIGH_VOLTAGE");
        inspectionTaskService.start(id, currentName(request));
        return Result.success();
    }

    /**
     * 完成巡检并上传照片；发现缺陷时同一事务内登记缺陷并关联任务。
     * 返回 defectNo（未发现缺陷时为 null）。
     */
    @PostMapping("/{id}/finish")
    public Result<Map<String, Object>> finish(@PathVariable Long id,
                                              @RequestBody(required = false) InspectionFinishRequest body,
                                              HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR", "REPAIRER");
        String defectNo = inspectionTaskService.finish(id, body == null ? new InspectionFinishRequest() : body);
        Map<String, Object> result = new HashMap<>();
        result.put("defectNo", defectNo);
        return Result.success(result);
    }

    private static String currentName(HttpServletRequest request) {
        com.njit.powerinsight.entity.User user = AuthContext.get(request);
        if (user == null || !org.springframework.util.StringUtils.hasText(user.getRealName())
                || "AGENT".equals(user.getRole())) {
            throw new com.njit.powerinsight.common.BusinessException(
                    com.njit.powerinsight.common.ResultCode.FORBIDDEN, "现场巡检必须由实名人员本人打卡");
        }
        return user.getRealName();
    }
}