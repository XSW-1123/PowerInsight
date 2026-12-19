package com.njit.powerinsight.service;

import com.njit.powerinsight.entity.Defect;
import com.njit.powerinsight.entity.Device;
import com.njit.powerinsight.entity.InspectionTask;
import com.njit.powerinsight.entity.WorkOrder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 运维数据看板服务：设备健康率、缺陷趋势、巡检完成率等核心指标。
 */
@Service
public class DashboardService {

    private final DeviceService deviceService;
    private final DefectService defectService;
    private final InspectionTaskService inspectionTaskService;
    private final WorkOrderService workOrderService;
    private final TicketService ticketService;
    private final AiAgentService aiAgentService;

    public DashboardService(DeviceService deviceService,
                            DefectService defectService,
                            InspectionTaskService inspectionTaskService,
                            WorkOrderService workOrderService,
                            TicketService ticketService,
                            AiAgentService aiAgentService) {
        this.deviceService = deviceService;
        this.defectService = defectService;
        this.inspectionTaskService = inspectionTaskService;
        this.workOrderService = workOrderService;
        this.ticketService = ticketService;
        this.aiAgentService = aiAgentService;
    }

    /**
     * 设备健康画像与预测性维护：聚合全站在册设备 + 各自历史缺陷，交由 AI 预测模型
     * 输出劣化趋势、风险分级、剩余安全窗口与维护建议。
     */
    public Map<String, Object> healthPortrait() {
        List<Device> devices = deviceService.list();
        Map<Long, List<Defect>> defectsByDevice = defectService.list().stream()
                .filter(d -> d.getDeviceId() != null)
                .collect(java.util.stream.Collectors.groupingBy(Defect::getDeviceId));
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        for (Device d : devices) {
            Map<String, Object> item = new HashMap<>();
            item.put("device", d);
            item.put("defects", defectsByDevice.getOrDefault(d.getId(), java.util.Collections.emptyList()));
            items.add(item);
        }
        return aiAgentService.predictHealth(items);
    }

    /** 看板总览指标。 */
    public Map<String, Object> overview() {
        List<Device> devices = deviceService.list();
        long total = devices.size();
        long running = devices.stream().filter(d -> "RUNNING".equals(d.getStatus())).count();
        double avgHealth = devices.stream()
                .filter(d -> d.getHealthScore() != null)
                .mapToInt(Device::getHealthScore)
                .average().orElse(0);
        long healthy = devices.stream()
                .filter(d -> d.getHealthScore() != null && d.getHealthScore() >= 80)
                .count();

        List<InspectionTask> tasks = inspectionTaskService.list();
        long totalTask = tasks.size();
        long finishedTask = tasks.stream().filter(t -> "FINISHED".equals(t.getStatus())).count();

        // 待办计数：驱动侧栏角标与看板提醒（借鉴运维系统的「待处理」聚合）
        Map<String, Long> defectByStatus = defectService.countByStatus();
        Map<String, Long> orderByStatus = workOrderService.countByStatus();
        long orderUnclosed = orderByStatus.entrySet().stream()
                .filter(e -> !"CLOSED".equals(e.getKey()))
                .mapToLong(Map.Entry::getValue).sum();
        long orderOverdue = workOrderService.list().stream()
                .peek(WorkOrderService::applySla)
                .filter(o -> !"CLOSED".equals(o.getStatus()) && Boolean.TRUE.equals(o.getSlaOverdue()))
                .count();

        Map<String, Object> result = new HashMap<>();
        result.put("deviceTotal", total);
        result.put("deviceRunning", running);
        result.put("avgHealthScore", Math.round(avgHealth * 100) / 100.0);
        result.put("healthyRate", total == 0 ? 0 : Math.round(healthy * 10000.0 / total) / 100.0);
        result.put("inspectionTotal", totalTask);
        result.put("inspectionFinished", finishedTask);
        result.put("inspectionCompletionRate", totalTask == 0 ? 0 : Math.round(finishedTask * 10000.0 / totalTask) / 100.0);
        result.put("defectTotal", defectService.count());
        result.put("defectByType", defectService.countByType());
        result.put("defectByLevel", defectService.countByLevel());
        result.put("defectOpen", defectByStatus.getOrDefault("OPEN", 0L));
        result.put("orderUnclosed", orderUnclosed);
        result.put("orderOverdue", orderOverdue);
        result.put("healthByType", healthByType(devices));
        return result;
    }

    /** 缺陷趋势（近 N 天）。 */
    public List<Map<String, Object>> defectTrend(int days) {
        return defectService.trendLastDays(days);
    }

    /**
     * 试点运行统计：AI 与人工的作业量与成效对照。
     *
     * <p>用途：支撑《试点运行报告》与「人工 vs Agent」对比实验——评委可据此核验
     * 「AI 是否真的在生产使用、占比多少、处置多快」，而不是只看演示。
     */
    public Map<String, Object> trialReport() {
        List<InspectionTask> tasks = inspectionTaskService.list();
        long taskTotal = tasks.size();
        long aiTasks = tasks.stream()
                .filter(t -> InspectionTaskService.AGENT_ASSIGNEE.equals(t.getAssignee()))
                .count();
        long manualTasks = taskTotal - aiTasks;

        List<Defect> defects = defectService.list();
        long defectTotal = defects.size();
        long aiDefects = defects.stream().filter(d -> "AI".equals(d.getSource())).count();
        long manualDefects = defectTotal - aiDefects;

        List<WorkOrder> orders = workOrderService.list();
        long orderTotal = orders.size();
        long closedOrders = orders.stream().filter(o -> "CLOSED".equals(o.getStatus())).count();
        // 仅统计时间线自洽（验收不早于创建）的样本，避免旧演示数据的负数时长污染指标
        List<WorkOrder> handled = orders.stream()
                .filter(o -> o.getCreateTime() != null && o.getAcceptTime() != null
                        && !o.getAcceptTime().isBefore(o.getCreateTime()))
                .collect(java.util.stream.Collectors.toList());
        double avgHandleHours = handled.stream()
                .mapToLong(o -> Duration.between(o.getCreateTime(), o.getAcceptTime()).toMinutes())
                .average().orElse(0) / 60.0;

        LocalDateTime since7 = LocalDate.now().minusDays(6).atStartOfDay();
        long aiTasks7 = tasks.stream()
                .filter(t -> InspectionTaskService.AGENT_ASSIGNEE.equals(t.getAssignee())
                        && t.getCreateTime() != null && !t.getCreateTime().isBefore(since7))
                .count();
        long defects7 = defects.stream()
                .filter(d -> d.getCreateTime() != null && !d.getCreateTime().isBefore(since7))
                .count();

        Map<String, Object> result = new HashMap<>();
        result.put("generatedAt", LocalDateTime.now());
        result.put("taskTotal", taskTotal);
        result.put("aiTasks", aiTasks);
        result.put("manualTasks", manualTasks);
        result.put("aiTaskRate", taskTotal == 0 ? 0 : Math.round(aiTasks * 10000.0 / taskTotal) / 100.0);
        result.put("defectTotal", defectTotal);
        result.put("aiDefects", aiDefects);
        result.put("manualDefects", manualDefects);
        result.put("aiDefectRate", defectTotal == 0 ? 0 : Math.round(aiDefects * 10000.0 / defectTotal) / 100.0);
        result.put("orderTotal", orderTotal);
        result.put("orderClosed", closedOrders);
        result.put("orderCloseRate", orderTotal == 0 ? 0 : Math.round(closedOrders * 10000.0 / orderTotal) / 100.0);
        result.put("avgHandleHours", Math.round(avgHandleHours * 100) / 100.0);
        result.put("handleSamples", handled.size());
        result.put("aiTasksLast7d", aiTasks7);
        result.put("defectsLast7d", defects7);
        result.put("deviceTotal", deviceService.count());
        return result;
    }

    /**
     * 设备状态评价（对齐行业规程「正常/注意/异常/严重」四级）。
     *
     * <p>规则：健康分映射四级；存在未闭环危急缺陷强制升为「严重」、
     * 未闭环严重缺陷至少「异常」；评价周期按设备重要性
     * （变压器/开关柜 12 个月，电表/直流屏 36 个月）推算下次评价日期。
     */
    public Map<String, Object> stateEvaluation() {
        List<Device> devices = deviceService.list();
        List<Defect> defects = defectService.list();
        Map<Long, List<Defect>> openByDevice = defects.stream()
                .filter(d -> d.getDeviceId() != null && !"CLOSED".equals(d.getStatus()))
                .collect(java.util.stream.Collectors.groupingBy(Defect::getDeviceId));

        List<Map<String, Object>> items = new java.util.ArrayList<>();
        Map<String, Long> levelCount = new HashMap<>();
        LocalDate today = LocalDate.now();
        for (Device d : devices) {
            int score = d.getHealthScore() == null ? 100 : d.getHealthScore();
            String level = score >= 90 ? "NORMAL" : score >= 75 ? "ATTENTION"
                    : score >= 60 ? "ABNORMAL" : "SERIOUS";
            List<Defect> open = openByDevice.getOrDefault(d.getId(), java.util.Collections.emptyList());
            boolean hasOpenCritical = open.stream().anyMatch(x -> "CRITICAL".equals(x.getDefectLevel()));
            boolean hasOpenSerious = open.stream().anyMatch(x -> "SERIOUS".equals(x.getDefectLevel()));
            if (hasOpenCritical) {
                level = "SERIOUS";
            } else if (hasOpenSerious && ("NORMAL".equals(level) || "ATTENTION".equals(level))) {
                level = "ABNORMAL";
            }
            int cycleMonths = ("TRANSFORMER".equals(d.getDeviceType())
                    || "SWITCHGEAR".equals(d.getDeviceType())) ? 12 : 36;
            Map<String, Object> item = new HashMap<>();
            item.put("deviceId", d.getId());
            item.put("deviceCode", d.getDeviceCode());
            item.put("deviceName", d.getDeviceName());
            item.put("deviceType", d.getDeviceType());
            item.put("healthScore", score);
            item.put("stateLevel", level);
            item.put("stateLevelCn", stateLevelCn(level));
            item.put("openDefects", open.size());
            item.put("evalCycleMonths", cycleMonths);
            item.put("nextEvaluationDate", nextEvalDate(d.getInstallDate(), cycleMonths, today));
            items.add(item);
            levelCount.merge(level, 1L, Long::sum);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("generatedAt", LocalDateTime.now());
        result.put("total", devices.size());
        result.put("levelCount", levelCount);
        result.put("items", items);
        return result;
    }

    private static String stateLevelCn(String level) {
        switch (level) {
            case "NORMAL": return "正常";
            case "ATTENTION": return "注意";
            case "ABNORMAL": return "异常";
            default: return "严重";
        }
    }

    /** 从投运日期起按周期滚动，推算第一个不早于今天的评价日期。 */
    private static LocalDate nextEvalDate(LocalDate installDate, int cycleMonths, LocalDate today) {
        if (installDate == null) {
            return today.plusMonths(cycleMonths);
        }
        LocalDate next = installDate.plusMonths(cycleMonths);
        while (next.isBefore(today)) {
            next = next.plusMonths(cycleMonths);
        }
        return next;
    }

    /**
     * 月度运行分析报告（对齐运维规程「每月运行分析、月度报表」要求）。
     *
     * <p>聚合当月：巡视执行与完成率、缺陷新增/闭环/SLA 达标率、工单处置时效、
     * 两票执行与合格率、设备状态评价分布，并给出环比与下月工作建议。
     */
    public Map<String, Object> monthlyReport(String month) {
        java.time.YearMonth ym = (month == null || month.isBlank())
                ? java.time.YearMonth.now() : java.time.YearMonth.parse(month);
        LocalDateTime start = ym.atDay(1).atStartOfDay();
        LocalDateTime end = ym.plusMonths(1).atDay(1).atStartOfDay();
        LocalDateTime prevStart = ym.minusMonths(1).atDay(1).atStartOfDay();

        List<InspectionTask> tasks = inspectionTaskService.list();
        long tasksPlanned = tasks.stream().filter(t -> t.getPlanDate() != null
                && !t.getPlanDate().isBefore(start.toLocalDate())
                && t.getPlanDate().isBefore(end.toLocalDate())).count();
        long tasksFinished = tasks.stream().filter(t -> t.getEndTime() != null
                && !t.getEndTime().isBefore(start) && t.getEndTime().isBefore(end)).count();

        List<Defect> defects = defectService.list();
        long defectsNew = defects.stream().filter(d -> inRange(d.getCreateTime(), start, end)).count();
        long defectsNewPrev = defects.stream().filter(d -> inRange(d.getCreateTime(), prevStart, start)).count();
        List<Defect> closed = defects.stream()
                .filter(d -> "CLOSED".equals(d.getStatus()) && inRange(d.getUpdateTime(), start, end))
                .collect(java.util.stream.Collectors.toList());
        long slaMet = closed.stream().filter(d -> {
            int hours = DefectService.SLA_HOURS.getOrDefault(d.getDefectLevel(), 2160);
            return d.getCreateTime() != null
                    && !d.getUpdateTime().isAfter(d.getCreateTime().plusHours(hours));
        }).count();

        List<WorkOrder> orders = workOrderService.list();
        long ordersNew = orders.stream().filter(o -> inRange(o.getCreateTime(), start, end)).count();
        List<WorkOrder> ordersClosed = orders.stream()
                .filter(o -> "CLOSED".equals(o.getStatus()) && inRange(o.getAcceptTime(), start, end)
                        && o.getCreateTime() != null && !o.getAcceptTime().isBefore(o.getCreateTime()))
                .collect(java.util.stream.Collectors.toList());
        double avgHandleHours = ordersClosed.stream()
                .mapToLong(o -> Duration.between(o.getCreateTime(), o.getAcceptTime()).toMinutes())
                .average().orElse(0) / 60.0;

        Map<String, Long> ticketByStatus = ticketService.countByStatus();
        List<com.njit.powerinsight.entity.Ticket> tickets = ticketService.list().stream()
                .filter(t -> inRange(t.getCreateTime(), start, end))
                .collect(java.util.stream.Collectors.toList());
        long ticketsFinished = tickets.stream().filter(t -> "FINISHED".equals(t.getStatus())).count();
        long ticketsQualified = tickets.stream().filter(DashboardService::ticketQualified).count();

        Map<String, Object> eval = stateEvaluation();
        @SuppressWarnings("unchecked")
        Map<String, Long> levelCount = (Map<String, Long>) eval.get("levelCount");

        List<String> suggestions = new java.util.ArrayList<>();
        if (!closed.isEmpty() && slaMet < closed.size()) {
            suggestions.add("本月 " + (closed.size() - slaMet) + " 项缺陷超期闭环，需加强消缺力量调度");
        }
        if (levelCount.getOrDefault("SERIOUS", 0L) > 0) {
            suggestions.add("存在「严重」状态设备 " + levelCount.get("SERIOUS") + " 台，应安排停电检修并缩短评价周期");
        }
        if (tasksPlanned > 0 && tasksFinished < tasksPlanned) {
            suggestions.add("本月巡检完成率 " + Math.round(tasksFinished * 100.0 / tasksPlanned)
                    + "%，未完成任务应顺延至下月计划并说明原因");
        }
        if (suggestions.isEmpty()) {
            suggestions.add("本月各项指标正常，按计划开展下月例行巡视与设备状态评价");
        }

        Map<String, Object> result = new HashMap<>();
        result.put("month", ym.toString());
        result.put("generatedAt", LocalDateTime.now());
        result.put("tasksPlanned", tasksPlanned);
        result.put("tasksFinished", tasksFinished);
        result.put("taskCompletionRate", tasksPlanned == 0 ? 100
                : Math.round(tasksFinished * 10000.0 / tasksPlanned) / 100.0);
        result.put("defectsNew", defectsNew);
        result.put("defectsNewPrevMonth", defectsNewPrev);
        result.put("defectsClosed", closed.size());
        result.put("slaMetCount", slaMet);
        result.put("slaMetRate", closed.isEmpty() ? 100
                : Math.round(slaMet * 10000.0 / closed.size()) / 100.0);
        result.put("ordersNew", ordersNew);
        result.put("ordersClosed", ordersClosed.size());
        result.put("avgHandleHours", Math.round(avgHandleHours * 100) / 100.0);
        result.put("ticketsNew", tickets.size());
        result.put("ticketsFinished", ticketsFinished);
        result.put("ticketsQualified", ticketsQualified);
        result.put("ticketQualifiedRate", tickets.isEmpty() ? 100
                : Math.round(ticketsQualified * 10000.0 / tickets.size()) / 100.0);
        result.put("ticketByStatus", ticketByStatus);
        result.put("stateLevelCount", levelCount);
        result.put("suggestions", suggestions);
        return result;
    }

    private static boolean inRange(LocalDateTime t, LocalDateTime start, LocalDateTime end) {
        return t != null && !t.isBefore(start) && t.isBefore(end);
    }

    /**
     * 票面是否合格：五防 5 条全部通过。
     *
     * <p>注意：MySQL JSON 列回读会规范化并插入空格（`"pass": true`），
     * 不能用 `contains("\"pass\":true")` 精确匹配，否则合格率被误算为 0。
     */
    static boolean ticketQualified(com.njit.powerinsight.entity.Ticket t) {
        String json = t == null ? null : t.getFiveCheck();
        if (json == null) {
            return false;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"pass\"\\s*:\\s*(true|false)").matcher(json);
        int total = 0;
        int passed = 0;
        while (m.find()) {
            total++;
            if ("true".equals(m.group(1))) {
                passed++;
            }
        }
        return total >= 5 && passed == total;
    }

    private Map<String, Object> healthByType(List<Device> devices) {
        Map<String, Object> map = new HashMap<>();
        devices.stream().collect(java.util.stream.Collectors.groupingBy(Device::getDeviceType))
                .forEach((type, list) -> {
                    double avg = list.stream().filter(d -> d.getHealthScore() != null)
                            .mapToInt(Device::getHealthScore).average().orElse(0);
                    map.put(type, Math.round(avg * 100) / 100.0);
                });
        return map;
    }
}