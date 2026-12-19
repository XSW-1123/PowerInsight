package com.njit.powerinsight.service;

import com.njit.powerinsight.entity.Defect;
import com.njit.powerinsight.entity.InspectionTask;
import com.njit.powerinsight.entity.WorkOrder;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 交接班日志：按《变电运维管理规定》的交接班内容聚合当日全部业务事件——
 * 巡视执行情况、缺陷发现与消缺、工单流转、环境联动、遗留事项，
 * 一键生成本班值班记录，供交接班双方核对签字。
 */
@Service
public class ShiftLogService {

    private final InspectionTaskService inspectionTaskService;
    private final DefectService defectService;
    private final WorkOrderService workOrderService;
    private final EnvService envService;
    private final TicketService ticketService;

    public ShiftLogService(InspectionTaskService inspectionTaskService,
                           DefectService defectService,
                           WorkOrderService workOrderService,
                           EnvService envService,
                           TicketService ticketService) {
        this.inspectionTaskService = inspectionTaskService;
        this.defectService = defectService;
        this.workOrderService = workOrderService;
        this.envService = envService;
        this.ticketService = ticketService;
    }

    private static boolean isToday(LocalDateTime t) {
        return t != null && t.toLocalDate().equals(LocalDate.now());
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> today() {
        LocalDate today = LocalDate.now();

        // 当日巡视执行
        List<InspectionTask> allTasks = inspectionTaskService.list();
        List<Map<String, Object>> tasksToday = allTasks.stream()
                .filter(t -> isToday(t.getStartTime()) || isToday(t.getCreateTime()))
                .map(t -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("taskNo", t.getTaskNo());
                    m.put("assignee", t.getAssignee());
                    m.put("status", t.getStatus());
                    m.put("remark", t.getRemark());
                    return m;
                }).collect(Collectors.toList());

        // 当日缺陷（新发现 + 闭环）
        List<Defect> allDefects = defectService.list();
        List<Map<String, Object>> defectsToday = new ArrayList<>();
        long closedToday = 0;
        for (Defect d : allDefects) {
            DefectService.applySla(d);
            if (isToday(d.getCreateTime())) {
                Map<String, Object> m = new HashMap<>();
                m.put("defectNo", d.getDefectNo());
                m.put("level", d.getDefectLevel());
                m.put("type", d.getDefectType());
                m.put("description", d.getDescription());
                m.put("status", d.getStatus());
                defectsToday.add(m);
            }
            if (isToday(d.getUpdateTime()) && "CLOSED".equals(d.getStatus())) {
                closedToday++;
            }
        }

        // 当日工单（派发 + 闭环）
        List<WorkOrder> allOrders = workOrderService.list();
        long ordersCreatedToday = allOrders.stream().filter(o -> isToday(o.getCreateTime())).count();
        long ordersClosedToday = allOrders.stream().filter(o -> isToday(o.getAcceptTime())).count();
        long ordersOpen = allOrders.stream().filter(o -> !"CLOSED".equals(o.getStatus())).count();
        List<Map<String, Object>> openOrders = allOrders.stream()
                .filter(o -> !"CLOSED".equals(o.getStatus()))
                .map(o -> {
                    WorkOrderService.applySla(o);
                    Map<String, Object> m = new HashMap<>();
                    m.put("orderNo", o.getOrderNo());
                    m.put("title", o.getTitle());
                    m.put("assignee", o.getAssignee());
                    m.put("status", o.getStatus());
                    m.put("priority", o.getPriority());
                    m.put("slaDueTime", o.getSlaDueTime());
                    m.put("slaOverdue", o.getSlaOverdue());
                    return m;
                }).collect(Collectors.toList());

        // 未终结票面：交接班必须逐张点交，不能只交接缺陷和工单。
        List<Map<String, Object>> openTickets = ticketService.list().stream()
                .filter(t -> !"FINISHED".equals(t.getStatus()) && !"CANCELLED".equals(t.getStatus()))
                .map(t -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("ticketNo", t.getTicketNo());
                    m.put("ticketType", t.getTicketType());
                    m.put("title", t.getTitle());
                    m.put("status", t.getStatus());
                    m.put("operatorName", t.getOperatorName());
                    m.put("guardian", t.getGuardian());
                    return m;
                }).collect(Collectors.toList());

        // 遗留事项：未闭环缺陷（含 SLA 超期）+ 未闭环工单
        List<Map<String, Object>> openDefects = allDefects.stream()
                .filter(d -> !"CLOSED".equals(d.getStatus()))
                .map(d -> {
                    DefectService.applySla(d);
                    Map<String, Object> m = new HashMap<>();
                    m.put("defectNo", d.getDefectNo());
                    m.put("level", d.getDefectLevel());
                    m.put("description", d.getDescription());
                    m.put("status", d.getStatus());
                    m.put("slaDeadline", d.getSlaDeadline());
                    m.put("slaOverdue", d.getSlaOverdue());
                    return m;
                }).collect(Collectors.toList());
        long slaOverdue = openDefects.stream().filter(d -> Boolean.TRUE.equals(d.get("slaOverdue"))).count();

        // 环境联动事件
        Map<String, Object> linkage = envService.linkage();
        List<Map<String, Object>> envEvents = (List<Map<String, Object>>) linkage.get("events");

        Map<String, Object> result = new HashMap<>();
        result.put("date", today.toString());
        result.put("generatedAt", LocalDateTime.now().toString().replace('T', ' ').substring(0, 19));
        result.put("inspections", tasksToday);
        result.put("defectsToday", defectsToday);
        result.put("defectsClosedToday", closedToday);
        result.put("ordersCreatedToday", ordersCreatedToday);
        result.put("ordersClosedToday", ordersClosedToday);
        result.put("ordersOpen", ordersOpen);
        result.put("openOrders", openOrders);
        result.put("openTickets", openTickets);
        result.put("envEvents", envEvents);
        result.put("openDefects", openDefects);
        result.put("slaOverdueCount", slaOverdue);
        return result;
    }
}
