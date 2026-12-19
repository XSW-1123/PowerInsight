package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.PageParams;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.common.SequenceNo;
import com.njit.powerinsight.entity.Ticket;
import com.njit.powerinsight.mapper.TicketMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 两票服务：工作票/操作票的拟票、五防校验、签发-许可-终结闭环。
 *
 * <p>状态机：DRAFT→ISSUED→EXECUTING→FINISHED，可作废 CANCELLED。
 * 签发前强制五防校验全部通过——「严禁无票工作、严禁不合格票签发」。
 */
@Service
public class TicketService extends ServiceImpl<TicketMapper, Ticket> {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 各操作要求的前置状态，防止跳步与回退破坏票面流转记录。 */
    private static final Map<String, String> REQUIRED_BEFORE = Map.of(
            "issue", "DRAFT",
            "permit", "ISSUED",
            "finish", "EXECUTING");

    public Page<Ticket> pageTickets(String ticketType, String status, long pageNum, long pageSize) {
        pageNum = PageParams.pageNum(pageNum);
        pageSize = PageParams.pageSize(pageSize);
        LambdaQueryWrapper<Ticket> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(ticketType)) {
            wrapper.eq(Ticket::getTicketType, ticketType);
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(Ticket::getStatus, status);
        }
        wrapper.orderByDesc(Ticket::getCreateTime);
        return this.page(new Page<>(pageNum, pageSize), wrapper);
    }

    /**
     * 拟票（草稿）：落库前即跑五防校验并随票存档，签发时复核。
     *
     * <p>synchronized 覆盖编号生成与落库全程，避免并发下重复票号
     * （与 WorkOrderService.createFromDefect 同理）。
     */
    public synchronized Ticket createDraft(String ticketType, Long deviceId, Long workOrderId,
                                           String title, String content, List<String> steps,
                                           String operatorName, String guardian,
                                           LocalDateTime plannedStart, LocalDateTime plannedEnd,
                                           String noticeText) {
        if (!"OPERATION".equals(ticketType) && !"WORK".equals(ticketType)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "票类型仅支持 OPERATION/WORK：" + ticketType);
        }
        if (!StringUtils.hasText(title)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "票面标题不能为空");
        }
        if (steps == null || steps.isEmpty() || steps.stream().anyMatch(s -> !StringUtils.hasText(s))) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "操作步骤不能为空或包含空白项");
        }
        if (!StringUtils.hasText(operatorName) || !StringUtils.hasText(guardian)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "操作人与监护人必须明确指定");
        }
        validateRoleSeparation(ticketType, null, null, operatorName, guardian);
        validateSchedule(plannedStart, plannedEnd);
        Ticket ticket = new Ticket();
        ticket.setTicketNo(nextNo());
        ticket.setTicketType(ticketType);
        ticket.setDeviceId(deviceId);
        ticket.setWorkOrderId(workOrderId);
        ticket.setTitle(title);
        ticket.setContent(content);
        ticket.setSteps(toJsonArray(steps));
        ticket.setFiveCheck(checkToJson(steps));
        ticket.setStatus("DRAFT");
        ticket.setOperatorName(operatorName);
        ticket.setGuardian(guardian);
        ticket.setPlannedStart(plannedStart);
        ticket.setPlannedEnd(plannedEnd);
        ticket.setNoticeText(noticeText);
        this.save(ticket);
        return ticket;
    }

    /** 签发：基于当前步骤重新计算五防，拒绝采信可能过期或被篡改的存档结果。 */
    public void issue(Long id, String issuer) {
        Ticket ticket = requireTransition(id, "issue");
        if (!StringUtils.hasText(issuer) || "巡检 Agent".equals(issuer)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "AI 不能代替具备资质的人员签发票面");
        }
        validateRoleSeparation(ticket.getTicketType(), issuer, ticket.getPermitter(),
                ticket.getOperatorName(), ticket.getGuardian());
        List<FivePreventionChecker.CheckItem> items = FivePreventionChecker.check(parseSteps(ticket.getSteps()));
        ticket.setFiveCheck(checkToJson(parseSteps(ticket.getSteps())));
        if (!FivePreventionChecker.allPassed(items)) {
            throw new BusinessException(ResultCode.CONFLICT, "当前步骤五防复核未全部通过，禁止签发本票");
        }
        ticket.setStatus("ISSUED");
        ticket.setIssuer(issuer);
        this.updateById(ticket);
    }

    /** 许可开工：许可人确认现场措施到位，且只能在批准的作业窗口内许可。 */
    public void permit(Long id, String permitter) {
        Ticket ticket = requireTransition(id, "permit");
        if (!StringUtils.hasText(permitter) || "巡检 Agent".equals(permitter)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "AI 不能代替许可人确认现场安全措施");
        }
        validateRoleSeparation(ticket.getTicketType(), ticket.getIssuer(), permitter,
                ticket.getOperatorName(), ticket.getGuardian());
        LocalDateTime now = LocalDateTime.now();
        if (ticket.getPlannedStart() != null && now.isBefore(ticket.getPlannedStart().minusMinutes(5))) {
            throw new BusinessException(ResultCode.CONFLICT, "尚未到计划开工时间，不能提前许可");
        }
        if (ticket.getPlannedEnd() != null && now.isAfter(ticket.getPlannedEnd())) {
            throw new BusinessException(ResultCode.CONFLICT, "已超过批准作业期限，应办理延期或重新开票");
        }
        ticket.setStatus("EXECUTING");
        ticket.setPermitter(permitter);
        this.updateById(ticket);
    }

    /** 工作终结：全部步骤逐项确认且完成现场交接后方可闭环。 */
    public void finish(Long id, String remark) {
        Ticket ticket = requireTransition(id, "finish");
        int required = parseSteps(ticket.getSteps()).size();
        int confirmed = nextRequiredIndex(ticket.getStepLogs());
        if (confirmed != required) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "尚有 " + (required - confirmed) + " 步未逐项确认，禁止提前终结");
        }
        if (!StringUtils.hasText(remark) || remark.trim().length() < 8) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "请填写现场终结说明（人员撤离、工具清点、接地措施及设备状态）");
        }
        ticket.setStatus("FINISHED");
        ticket.setRemark(remark.trim());
        this.updateById(ticket);
    }

    /** 作废：草稿/已签发可作废，执行中与已终结不可。 */
    public void cancel(Long id) {
        Ticket ticket = this.getById(id);
        if (ticket == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "票不存在：" + id);
        }
        if (!"DRAFT".equals(ticket.getStatus()) && !"ISSUED".equals(ticket.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "当前状态 " + ticket.getStatus() + " 不可作废（仅草稿/已签发可作废）");
        }
        ticket.setStatus("CANCELLED");
        this.updateById(ticket);
    }

    /** 按状态统计数量（月度运行分析报表用）。 */
    public Map<String, Long> countByStatus() {
        Map<String, Long> map = new HashMap<>();
        for (Ticket t : this.list()) {
            map.merge(t.getStatus(), 1L, Long::sum);
        }
        return map;
    }

    /** 操作序列数字预演：步骤状态快照 + 风险定位 + 五防结果。 */
    public Map<String, Object> rehearse(List<String> steps) {
        return FivePreventionChecker.rehearse(steps);
    }

    /** 工作票三角色分离；操作票至少保证操作/监护及审批/操作分离。 */
    public static void validateRoleSeparation(String ticketType, String issuer, String permitter,
                                              String operator, String guardian) {
        if (StringUtils.hasText(operator) && operator.trim().equals(norm(guardian))) {
            throw new BusinessException(ResultCode.CONFLICT, "操作人与监护人不得为同一人");
        }
        if (StringUtils.hasText(issuer) && (issuer.trim().equals(norm(operator))
                || issuer.trim().equals(norm(guardian)))) {
            throw new BusinessException(ResultCode.CONFLICT, "签发人不得兼任本票操作人或监护人");
        }
        if (StringUtils.hasText(permitter) && (permitter.trim().equals(norm(operator))
                || permitter.trim().equals(norm(guardian)))) {
            throw new BusinessException(ResultCode.CONFLICT, "许可人不得兼任本票操作人或监护人");
        }
        if ("WORK".equals(ticketType) && StringUtils.hasText(issuer)
                && issuer.trim().equals(norm(permitter))) {
            throw new BusinessException(ResultCode.CONFLICT, "工作票签发人、许可人和工作负责人三者不得为同一人");
        }
    }

    /** 计划开始与结束必须齐全且先后自洽，防止无批准作业窗口的票面进入执行。 */
    public static void validateSchedule(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "计划开始与结束时间不能为空");
        }
        if (!end.isAfter(start)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "计划结束时间必须晚于开始时间");
        }
        if (java.time.Duration.between(start, end).toDays() > 15) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "作业窗口超过 15 天，请重新评估并办理票据");
        }
    }

    /** 对任意步骤序列跑五防校验（拟票预览与 AI 工具共用）。 */
    public List<FivePreventionChecker.CheckItem> checkSteps(List<String> steps) {
        return FivePreventionChecker.check(steps);
    }

    /**
     * 现场逐项执行：强制按顺序确认，禁止跳项漏项（对齐商业两票系统要求）。
     *
     * @param index 步骤序号（0 起），必须等于当前已确认步数
     */
    public void confirmStep(Long id, int index, String operator) {
        Ticket ticket = this.getById(id);
        if (ticket == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "票不存在：" + id);
        }
        if (!"EXECUTING".equals(ticket.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "票当前状态为 " + ticket.getStatus() + "，仅执行中的票可逐项确认");
        }
        if (!StringUtils.hasText(operator) || !operator.trim().equals(norm(ticket.getOperatorName()))) {
            throw new BusinessException(ResultCode.FORBIDDEN, "仅票面指定的操作人可确认执行，禁止代签或冒名操作");
        }
        List<String> steps = parseSteps(ticket.getSteps());
        int confirmed = nextRequiredIndex(ticket.getStepLogs());
        if (confirmed >= steps.size()) {
            throw new BusinessException(ResultCode.CONFLICT, "全部步骤已执行完毕，请办理票面终结");
        }
        if (index != confirmed) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "禁止跳项：当前应确认第 " + (confirmed + 1) + " 步，收到第 " + (index + 1) + " 步");
        }
        ticket.setStepLogs(appendLog(ticket.getStepLogs(), index, operator));
        this.updateById(ticket);
    }

    /** 已确认步数 = 下一条应确认的序号（日志由 confirmStep 保证连续）。 */
    public static int nextRequiredIndex(String stepLogs) {
        if (!StringUtils.hasText(stepLogs)) {
            return 0;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"index\"\\s*:\\s*(\\d+)").matcher(stepLogs);
        int max = -1;
        while (m.find()) {
            max = Math.max(max, Integer.parseInt(m.group(1)));
        }
        return max + 1;
    }

    /** 可调用的历史票（同一设备的已终结/执行过票面），支撑「调用历史票」开票方式。 */
    public List<Ticket> history(Long deviceId, String ticketType, int limit) {
        LambdaQueryWrapper<Ticket> wrapper = new LambdaQueryWrapper<>();
        if (deviceId != null) {
            wrapper.eq(Ticket::getDeviceId, deviceId);
        }
        if (StringUtils.hasText(ticketType)) {
            wrapper.eq(Ticket::getTicketType, ticketType);
        }
        wrapper.in(Ticket::getStatus, java.util.List.of("FINISHED", "EXECUTING", "ISSUED"))
                .orderByDesc(Ticket::getCreateTime)
                .last("LIMIT " + Math.min(Math.max(limit, 1), 20));
        return this.list(wrapper);
    }

    /** 某工单关联的全部票面（工作票/安全措施操作票），供工单详情联动展示。 */
    public List<Ticket> byWorkOrder(Long workOrderId) {
        return this.list(new LambdaQueryWrapper<Ticket>()
                .eq(Ticket::getWorkOrderId, workOrderId)
                .orderByAsc(Ticket::getCreateTime));
    }

    /** 解析步骤 JSON（系统自身生成，不含转义引号场景）。 */
    public static List<String> parseSteps(String json) {
        List<String> steps = new java.util.ArrayList<>();
        if (!StringUtils.hasText(json)) {
            return steps;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        while (m.find()) {
            steps.add(m.group(1).replace("\\\"", "\"").replace("\\\\", "\\"));
        }
        return steps;
    }

    private static String appendLog(String old, int index, String operator) {
        String entry = "{\"index\":" + index + ",\"at\":\""
                + LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                + "\",\"operator\":\"" + escape(operator == null ? "" : operator) + "\"}";
        if (!StringUtils.hasText(old) || "[]".equals(old.trim())) {
            return "[" + entry + "]";
        }
        String trimmed = old.trim();
        return trimmed.substring(0, trimmed.length() - 1) + "," + entry + "]";
    }

    /** 五防校验结果 → JSON 字符串存档。 */
    public static String checkToJson(List<String> steps) {
        StringBuilder sb = new StringBuilder("[");
        List<FivePreventionChecker.CheckItem> items = FivePreventionChecker.check(steps);
        for (int i = 0; i < items.size(); i++) {
            FivePreventionChecker.CheckItem it = items.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"name\":\"").append(it.getName())
                    .append("\",\"pass\":").append(it.isPass())
                    .append(",\"detail\":\"").append(escape(it.getDetail())).append("\"}");
        }
        return sb.append(']').toString();
    }

    private static String toJsonArray(List<String> steps) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < steps.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('\"').append(escape(steps.get(i))).append('\"');
        }
        return sb.append(']').toString();
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String norm(String value) {
        return value == null ? null : value.trim();
    }

    private Ticket requireTransition(Long id, String action) {
        Ticket ticket = this.getById(id);
        if (ticket == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "票不存在：" + id);
        }
        String required = REQUIRED_BEFORE.get(action);
        if (!required.equals(ticket.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "票当前状态为 " + ticket.getStatus()
                    + "，不能执行该操作（需处于 " + required + "）");
        }
        return ticket;
    }

    private synchronized String nextNo() {
        String prefix = "TK-" + LocalDate.now().format(NO_FMT) + "-";
        Ticket last = this.getOne(new LambdaQueryWrapper<Ticket>()
                .likeRight(Ticket::getTicketNo, prefix)
                .orderByDesc(Ticket::getTicketNo)
                .last("LIMIT 1"), false);
        return SequenceNo.next(prefix, last == null ? null : last.getTicketNo());
    }
}
