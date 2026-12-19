package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.PageParams;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.common.SequenceNo;
import com.njit.powerinsight.entity.Defect;
import com.njit.powerinsight.entity.Ticket;
import com.njit.powerinsight.entity.WorkOrder;
import com.njit.powerinsight.mapper.DefectMapper;
import com.njit.powerinsight.mapper.TicketMapper;
import com.njit.powerinsight.mapper.WorkOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.Duration;
import java.util.HashMap;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 工单服务：支持工单派发、处理、验收闭环。
 *
 * <p>状态机：CREATED→ASSIGNED→HANDLING→ACCEPTING→CLOSED，闭环后不可回退。
 */
@Service
public class WorkOrderService extends ServiceImpl<WorkOrderMapper, WorkOrder> {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /**
     * 工单响应目标（小时），属于产品可配置的服务承诺，用于提醒与统计，
     * 不是国家法规强制时限；缺陷消缺时限仍由 DefectService 管理。
     */
    public static final Map<String, Integer> RESPONSE_HOURS = Map.of(
            "URGENT", 4, "HIGH", 8, "MIDDLE", 24, "LOW", 48);

    public static void applySla(WorkOrder order) {
        if (order == null) return;
        LocalDateTime due = order.getSlaDueTime();
        if (due == null && order.getCreateTime() != null) {
            int hours = RESPONSE_HOURS.getOrDefault(order.getPriority(), RESPONSE_HOURS.get("MIDDLE"));
            due = order.getCreateTime().plusHours(hours);
            order.setSlaDueTime(due);
        }
        if (due == null) return;
        LocalDateTime now = LocalDateTime.now();
        order.setSlaRemainingHours(Duration.between(now, due).toHours());
        if ("CLOSED".equals(order.getStatus())) {
            order.setSlaOverdue(false);
            LocalDateTime closedAt = order.getAcceptTime() != null ? order.getAcceptTime() : order.getFinishTime();
            order.setSlaMissed(closedAt != null && closedAt.isAfter(due));
        } else {
            order.setSlaOverdue(now.isAfter(due));
            order.setSlaMissed(false);
        }
    }

    private final DefectMapper defectMapper;
    private final TicketMapper ticketMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private NotificationService notificationService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.njit.powerinsight.mapper.UserMapper userMapper;

    public WorkOrderService(DefectMapper defectMapper, TicketMapper ticketMapper) {
        this.defectMapper = defectMapper;
        this.ticketMapper = ticketMapper;
    }

    /** 各操作要求的前置状态，不满足即拒绝（防止跳步与回退破坏流转记录）。 */
    private static final Map<String, String> REQUIRED_BEFORE = Map.of(
            "assign", "CREATED",
            "handle", "ASSIGNED",
            "finish", "HANDLING",
            "accept", "ACCEPTING");

    public Page<WorkOrder> pageOrders(String status, String assignee, long pageNum, long pageSize) {
        pageNum = PageParams.pageNum(pageNum);
        pageSize = PageParams.pageSize(pageSize);
        LambdaQueryWrapper<WorkOrder> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(status)) {
            wrapper.eq(WorkOrder::getStatus, status);
        }
        if (StringUtils.hasText(assignee)) {
            wrapper.eq(WorkOrder::getAssignee, assignee);
        }
        wrapper.orderByDesc(WorkOrder::getCreateTime);
        Page<WorkOrder> page = this.page(new Page<>(pageNum, pageSize), wrapper);
        page.getRecords().forEach(WorkOrderService::applySla);
        return page;
    }

    /** 详情同时返回 SLA 计算字段，保证列表与详情口径一致。 */
    public WorkOrder detail(Long id) {
        WorkOrder order = this.getById(id);
        if (order != null) applySla(order);
        return order;
    }

    /** 按状态统计数量（供看板待办角标）。 */
    public Map<String, Long> countByStatus() {
        Map<String, Long> map = new HashMap<>();
        for (Map<String, Object> row : baseMapper.countGroupByStatus()) {
            map.put(String.valueOf(row.get("name")), ((Number) row.get("cnt")).longValue());
        }
        return map;
    }

    /**
     * 由缺陷自动生成工单（AI 工单 Agent 的工具后端）。
     *
     * <p>synchronized 覆盖编号生成与落库全程，避免并发下 SELECT MAX 与
     * INSERT 之间的竞态产生重复工单号（与 DefectService.createFromAi 同理）。
     *
     * @param assignee 指定处理人时直接进入「已派发」，否则为「待派发」
     */
    @Transactional(rollbackFor = Exception.class)
    public synchronized WorkOrder createFromDefect(Long defectId, Long deviceId, String title, String content,
                                                    String assignee, String priority) {
        Defect defect = null;
        if (defectId != null) {
            defect = defectMapper.selectById(defectId);
            if (defect == null) {
                throw new BusinessException(ResultCode.NOT_FOUND, "缺陷不存在：" + defectId + "，无法生成工单");
            }
            if ("CLOSED".equals(defect.getStatus())) {
                throw new BusinessException(ResultCode.CONFLICT, "已闭环缺陷不能重复开单");
            }
            Long active = this.count(new LambdaQueryWrapper<WorkOrder>()
                    .eq(WorkOrder::getDefectId, defectId)
                    .ne(WorkOrder::getStatus, "CLOSED"));
            if (active != null && active > 0) {
                throw new BusinessException(ResultCode.CONFLICT, "该缺陷已有未闭环工单，禁止重复开单");
            }
        }
        WorkOrder order = new WorkOrder();
        order.setOrderNo(nextNo());
        order.setDefectId(defectId);
        order.setDeviceId(deviceId);
        order.setTitle(StringUtils.hasText(title) ? title : "缺陷处理工单");
        order.setContent(content);
        order.setAssignee(assignee);
        order.setPriority(priority == null ? "MIDDLE" : priority);
        if (!RESPONSE_HOURS.containsKey(order.getPriority())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "工单优先级仅支持 LOW/MIDDLE/HIGH/URGENT");
        }
        if (StringUtils.hasText(assignee)) validateAssignee(assignee);
        order.setStatus(StringUtils.hasText(assignee) ? "ASSIGNED" : "CREATED");
        int responseHours = RESPONSE_HOURS.getOrDefault(order.getPriority(), RESPONSE_HOURS.get("MIDDLE"));
        order.setSlaDueTime(LocalDateTime.now().plusHours(responseHours));
        if (StringUtils.hasText(assignee)) {
            order.setAssignTime(LocalDateTime.now());
        }
        this.save(order);
        if (notificationService != null) {
            notificationService.notifySafe("WORKORDER",
                    "URGENT".equals(order.getPriority()) ? "CRITICAL" : "WARNING",
                    "新工单 " + order.getOrderNo(),
                    order.getTitle() + "，处理人：" + (StringUtils.hasText(assignee) ? assignee : "待派发"),
                    "REPAIRER", StringUtils.hasText(assignee) ? assignee : null,
                    "WORKORDER", order.getId());
            notificationService.notifySafe("WORKORDER", "INFO", "工单已创建 " + order.getOrderNo(),
                    order.getTitle(), "ADMIN", null, "WORKORDER", order.getId());
        }
        if (defect != null && "OPEN".equals(defect.getStatus())) {
            defect.setStatus("HANDLING");
            defectMapper.updateById(defect);
        }
        return order;
    }

    public void assign(Long id, String assignee) {
        validateAssignee(assignee);
        WorkOrder order = requireTransition(id, "assign");
        order.setAssignee(assignee);
        order.setStatus("ASSIGNED");
        order.setAssignTime(LocalDateTime.now());
        this.updateById(order);
    }

    /** 处理人必须是已审批、在用的维修人员，禁止手输不存在或已停用的人名。 */
    private void validateAssignee(String assignee) {
        if (!StringUtils.hasText(assignee) || userMapper == null) return;
        Long active = userMapper.selectCount(new LambdaQueryWrapper<com.njit.powerinsight.entity.User>()
                .eq(com.njit.powerinsight.entity.User::getRealName, assignee.trim())
                .eq(com.njit.powerinsight.entity.User::getStatus, AuthService.STATUS_ACTIVE)
                .eq(com.njit.powerinsight.entity.User::getRole, "REPAIRER"));
        if (active == null || active == 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "处理人不是在用维修人员或账号已停用：" + assignee);
        }
        if (active > 1) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "存在同名维修人员，请由管理员按账号确认处理人");
        }
    }

    public void handle(Long id, String operator) {
        WorkOrder order = requireTransition(id, "handle");
        requireAssignee(order, operator);
        order.setStatus("HANDLING");
        order.setHandleTime(LocalDateTime.now());
        this.updateById(order);
    }

    public void finish(Long id, String remark, String causeAnalysis, String spareParts, String operator) {
        WorkOrder order = requireTransition(id, "finish");
        requireAssignee(order, operator);
        if (!StringUtils.hasText(remark) || remark.trim().length() < 4) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "处理结果不能为空，请说明维修、试验及复测结果");
        }
        if (!StringUtils.hasText(causeAnalysis) || causeAnalysis.trim().length() < 4) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请填写故障原因分析，不能只写处理结果");
        }
        order.setStatus("ACCEPTING");
        order.setFinishTime(LocalDateTime.now());
        order.setRemark(remark.trim());
        order.setCauseAnalysis(causeAnalysis.trim());
        order.setSpareParts(StringUtils.hasText(spareParts) ? spareParts.trim() : null);
        this.updateById(order);
    }

    /** 验收同时闭环缺陷；存在未终结/未作废的关联票面时禁止验收。 */
    @Transactional(rollbackFor = Exception.class)
    public void accept(Long id, String acceptanceNote) {
        WorkOrder order = requireTransition(id, "accept");
        Long activeTickets = ticketMapper.selectCount(new LambdaQueryWrapper<Ticket>()
                .eq(Ticket::getWorkOrderId, id)
                .notIn(Ticket::getStatus, java.util.Arrays.asList("FINISHED", "CANCELLED")));
        if (activeTickets != null && activeTickets > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "关联工作票/操作票尚未终结，禁止验收闭环");
        }
        order.setStatus("CLOSED");
        order.setAcceptTime(LocalDateTime.now());
        order.setAcceptanceNote(StringUtils.hasText(acceptanceNote) ? acceptanceNote.trim() : "验收合格");
        this.updateById(order);
        if (order.getDefectId() != null) {
            Defect defect = defectMapper.selectById(order.getDefectId());
            if (defect == null) {
                throw new BusinessException(ResultCode.NOT_FOUND, "关联缺陷不存在，无法完成验收");
            }
            defect.setStatus("CLOSED");
            defectMapper.updateById(defect);
        }
    }

    private void requireAssignee(WorkOrder order, String operator) {
        if (!StringUtils.hasText(operator) || !operator.trim().equals(norm(order.getAssignee()))) {
            throw new BusinessException(ResultCode.FORBIDDEN, "仅工单指定处理人可执行该操作");
        }
    }

    private static String norm(String value) {
        return value == null ? null : value.trim();
    }

    /** 按状态机校验操作合法性：工单不存在 → 404；前置状态不符 → 业务异常。 */
    private WorkOrder requireTransition(Long id, String action) {
        WorkOrder order = this.getById(id);
        if (order == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "工单不存在：" + id);
        }
        String required = REQUIRED_BEFORE.get(action);
        if (!required.equals(order.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "工单当前状态为 " + order.getStatus()
                    + "，不能执行该操作（需处于 " + required + "）");
        }
        return order;
    }

    private synchronized String nextNo() {
        String prefix = "WO-" + LocalDate.now().format(NO_FMT) + "-";
        WorkOrder last = this.getOne(new LambdaQueryWrapper<WorkOrder>()
                .likeRight(WorkOrder::getOrderNo, prefix)
                .orderByDesc(WorkOrder::getOrderNo)
                .last("LIMIT 1"), false);
        return SequenceNo.next(prefix, last == null ? null : last.getOrderNo());
    }
}