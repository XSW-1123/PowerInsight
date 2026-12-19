package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.PageParams;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.common.SequenceNo;
import com.njit.powerinsight.dto.AgentPatrolRequest;
import com.njit.powerinsight.entity.Defect;
import com.njit.powerinsight.entity.Device;
import com.njit.powerinsight.entity.InspectionTask;
import com.njit.powerinsight.mapper.DefectMapper;
import com.njit.powerinsight.mapper.InspectionTaskMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 巡检任务服务：支持巡检计划自动派发、打卡、缺陷上报，以及 AI 自主巡检归档。
 */
@Service
public class InspectionTaskService extends ServiceImpl<InspectionTaskMapper, InspectionTask> {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** Agent 巡检任务的固定执行人标识（前端据此显示 AI 徽标） */
    public static final String AGENT_ASSIGNEE = "巡检 Agent";

    private final DeviceService deviceService;
    private final DefectMapper defectMapper;
    private final DefectService defectService;

    public InspectionTaskService(DeviceService deviceService, DefectMapper defectMapper,
                                 DefectService defectService) {
        this.deviceService = deviceService;
        this.defectMapper = defectMapper;
        this.defectService = defectService;
    }

    public Page<InspectionTask> pageTasks(String status, String assignee, long pageNum, long pageSize) {
        markOverdue();
        pageNum = PageParams.pageNum(pageNum);
        pageSize = PageParams.pageSize(pageSize);
        LambdaQueryWrapper<InspectionTask> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(status)) {
            wrapper.eq(InspectionTask::getStatus, status);
        }
        if (StringUtils.hasText(assignee)) {
            wrapper.eq(InspectionTask::getAssignee, assignee);
        }
        wrapper.orderByDesc(InspectionTask::getPlanDate);
        return this.page(new Page<>(pageNum, pageSize), wrapper);
    }

    /**
     * 巡检计划自动派发：为「下次巡检日期 ≤ 今天」的运行中设备自动生成待执行巡检任务。
     *
     * @return 本次生成的任务数量
     */
    @Transactional(rollbackFor = Exception.class)
    public int autoDispatch() {
        LocalDate today = LocalDate.now();
        List<Device> dueDevices = deviceService.list(new LambdaQueryWrapper<Device>()
                .le(Device::getNextInspectDate, today)
                .eq(Device::getStatus, "RUNNING"));
        int count = 0;
        for (Device device : dueDevices) {
            InspectionTask task = new InspectionTask();
            task.setTaskNo(nextNo());
            task.setDeviceId(device.getId());
            task.setPlanDate(today);
            task.setAssignee("待分配");
            task.setStatus("PENDING");
            task.setChecklist(defaultChecklist(device.getDeviceType()));
            this.save(task);
            // 顺延下一巡检周期，避免重复派发
            int cycle = device.getInspectCycleDays() == null ? 30 : device.getInspectCycleDays();
            device.setNextInspectDate(today.plusDays(cycle));
            deviceService.updateById(device);
            count++;
        }
        return count;
    }

    /**
     * AI 自主巡检归档：把 Agent 全站巡检的逐台结果写成真实的巡检任务记录
     * （执行人 = 巡检 Agent，状态直接 FINISHED），缺陷记录反向关联任务 ID，
     * 并顺延设备下次巡检日期——AI 的执行与人工巡检在同一条业务账上，可追溯可考核。
     *
     * @return 归档的任务数量
     */
    @Transactional(rollbackFor = Exception.class)
    public int saveAgentPatrol(AgentPatrolRequest request) {
        if (request == null || request.getItems() == null || request.getItems().isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "归档明细不能为空");
        }
        LocalDate today = LocalDate.now();
        int count = 0;
        for (AgentPatrolRequest.Item item : request.getItems()) {
            if (item.getDeviceId() == null) {
                continue;
            }
            Device device = deviceService.getById(item.getDeviceId());
            if (device == null) {
                continue;
            }
            InspectionTask task = new InspectionTask();
            task.setTaskNo(nextNo());
            task.setDeviceId(device.getId());
            task.setPlanDate(today);
            task.setAssignee(AGENT_ASSIGNEE);
            task.setStatus("FINISHED");
            task.setChecklist(defaultChecklist(device.getDeviceType()));
            LocalDateTime now = LocalDateTime.now();
            task.setStartTime(now);
            task.setEndTime(now);
            if (StringUtils.hasText(item.getPhoto())) {
                task.setPhotos("[\"" + item.getPhoto() + "\"]");
            }
            String remark = StringUtils.hasText(item.getResult()) ? item.getResult() : "未发现明显缺陷";
            if (StringUtils.hasText(request.getSummary())) {
                task.setRemark(request.getSummary() + "｜" + remark);
            } else {
                task.setRemark(remark);
            }
            this.save(task);

            // 缺陷反向关联本次巡检任务（发现—定级—处置—验收 的起点可追溯）
            if (StringUtils.hasText(item.getDefectNo())) {
                List<Defect> found = defectMapper.selectList(new LambdaQueryWrapper<Defect>()
                        .eq(Defect::getDefectNo, item.getDefectNo()).last("LIMIT 1"));
                if (!found.isEmpty()) {
                    Defect defect = found.get(0);
                    defect.setInspectionTaskId(task.getId());
                    defectMapper.updateById(defect);
                }
            }

            // AI 巡检等同完成一次巡检，顺延设备下次巡检日期
            int cycle = device.getInspectCycleDays() == null ? 30 : device.getInspectCycleDays();
            device.setNextInspectDate(today.plusDays(cycle));
            deviceService.updateById(device);
            count++;
        }
        return count;
    }

    /** 现场打卡：待执行/已逾期任务均可开始（逾期补检）。 */
    public void start(Long taskId, String assignee) {
        InspectionTask task = require(taskId);
        if (!"PENDING".equals(task.getStatus()) && !"OVERDUE".equals(task.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "任务当前状态为 " + task.getStatus() + "，不能重复打卡");
        }
        task.setStatus("RUNNING");
        task.setStartTime(LocalDateTime.now());
        if (StringUtils.hasText(assignee)) {
            if (StringUtils.hasText(task.getAssignee()) && !"待分配".equals(task.getAssignee())
                    && !assignee.trim().equals(task.getAssignee().trim())) {
                throw new BusinessException(ResultCode.FORBIDDEN, "仅任务指定执行人可打卡，需改派请先联系班长");
            }
            task.setAssignee(assignee.trim());
        }
        this.updateById(task);
    }

    /** 完成巡检并上传现场照片（须先打卡进入执行中）。 */
    @Transactional(rollbackFor = Exception.class)
    public String finish(Long taskId, com.njit.powerinsight.dto.InspectionFinishRequest req) {
        InspectionTask task = require(taskId);
        if (!"RUNNING".equals(task.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "任务尚未打卡执行，不能直接完成（当前状态 " + task.getStatus() + "）");
        }
        java.util.List<String> photos = req == null ? null : req.getPhotos();
        if (photos == null || photos.stream().noneMatch(StringUtils::hasText)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "至少上传一张现场照片，不能无证据完成巡检");
        }
        validateCheckResults(task.getChecklist(), req.getCheckResults());
        boolean hasAbnormal = req.getCheckResults().stream()
                .anyMatch(r -> "ABNORMAL".equals(r.getStatus()));
        if (hasAbnormal && !StringUtils.hasText(req.getDefectType())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "存在异常巡检项，必须同步登记缺陷，禁止只写备注不闭环");
        }
        if (StringUtils.hasText(req.getDefectLevel())
                && !DefectService.SLA_HOURS.containsKey(req.getDefectLevel())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "缺陷等级仅支持 GENERAL/SERIOUS/CRITICAL");
        }
        task.setStatus("FINISHED");
        task.setEndTime(LocalDateTime.now());
        task.setRemark(req.getRemark());
        task.setCheckResults(checkResultsToJson(req.getCheckResults()));
        if (photos != null && !photos.isEmpty()) {
            task.setPhotos(photos.stream()
                    .filter(StringUtils::hasText)
                    .map(p -> "\"" + p + "\"")
                    .collect(Collectors.joining(",", "[", "]")));
        }
        this.updateById(task);

        // 真实业务：巡视发现异常当场定性并登记缺陷，反向关联本次巡检任务
        if (req == null || !StringUtils.hasText(req.getDefectType())) {
            return null;
        }
        Defect defect = new Defect();
        defect.setDeviceId(task.getDeviceId());
        defect.setInspectionTaskId(task.getId());
        defect.setDefectType(req.getDefectType());
        defect.setDefectLevel(StringUtils.hasText(req.getDefectLevel()) ? req.getDefectLevel() : "GENERAL");
        defect.setSource("MANUAL");
        String image = StringUtils.hasText(req.getDefectImageUrl()) ? req.getDefectImageUrl()
                : (photos == null || photos.isEmpty() ? null : photos.get(0));
        defect.setImageUrl(image);
        defect.setDescription(StringUtils.hasText(req.getDefectDescription())
                ? req.getDefectDescription() : "巡检发现" + req.getDefectType());
        defect.setSuggestion(req.getDefectSuggestion());
        defect.setStatus("OPEN");
        Defect saved = defectService.createFromAi(defect);
        return saved.getDefectNo();
    }

    /** 结构化巡检校验：逐项覆盖、状态合法、测量项必须有实测值和单位。 */
    public static void validateCheckResults(String checklistJson,
                                            List<com.njit.powerinsight.dto.InspectionFinishRequest.CheckResult> results) {
        List<String> expected = parseChecklist(checklistJson);
        if (expected.isEmpty()) {
            throw new BusinessException(ResultCode.CONFLICT, "任务未配置巡检清单，不能完成巡检");
        }
        if (results == null || results.size() != expected.size()) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "须逐项填写 " + expected.size() + " 个巡检结果，不能漏项");
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (com.njit.powerinsight.dto.InspectionFinishRequest.CheckResult result : results) {
            if (result == null || !StringUtils.hasText(result.getItem()) || !expected.contains(result.getItem().trim())) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "巡检项与任务清单不一致");
            }
            String item = result.getItem().trim();
            if (!seen.add(item)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "巡检项重复提交：" + item);
            }
            if (!"NORMAL".equals(result.getStatus()) && !"ABNORMAL".equals(result.getStatus())) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "巡检项状态仅支持 NORMAL/ABNORMAL：" + item);
            }
            boolean measurement = item.contains("温") || item.contains("读数")
                    || item.contains("电流") || item.contains("电压");
            if (measurement && (!StringUtils.hasText(result.getValue()) || !StringUtils.hasText(result.getUnit()))) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "测量项必须填写实测值与单位：" + item);
            }
            if (item.contains("温") && StringUtils.hasText(result.getValue())) {
                try {
                    Double.parseDouble(result.getValue().trim());
                } catch (NumberFormatException e) {
                    throw new BusinessException(ResultCode.PARAM_ERROR, "温度实测值必须是数字：" + item);
                }
            }
        }
        if (!seen.containsAll(expected)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "存在未填写的巡检项");
        }
    }

    private static List<String> parseChecklist(String json) {
        List<String> items = new ArrayList<>();
        if (!StringUtils.hasText(json)) {
            return items;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        while (matcher.find()) {
            items.add(matcher.group(1));
        }
        return items;
    }

    private static String checkResultsToJson(
            List<com.njit.powerinsight.dto.InspectionFinishRequest.CheckResult> results) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < results.size(); i++) {
            com.njit.powerinsight.dto.InspectionFinishRequest.CheckResult r = results.get(i);
            if (i > 0) json.append(',');
            json.append("{\"item\":\"").append(escapeJson(r.getItem().trim()))
                    .append("\",\"status\":\"").append(r.getStatus())
                    .append("\",\"value\":\"").append(escapeJson(r.getValue()))
                    .append("\",\"unit\":\"").append(escapeJson(r.getUnit())).append("\"}");
        }
        return json.append(']').toString();
    }

    private static String escapeJson(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** 班长/管理员指派巡检任务执行人（未开始执行的任务才可改派）。 */
    public void assign(Long taskId, String assignee) {
        if (!StringUtils.hasText(assignee)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "执行人不能为空");
        }
        InspectionTask task = require(taskId);
        if (!"PENDING".equals(task.getStatus()) && !"OVERDUE".equals(task.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "任务当前状态为 " + task.getStatus() + "，不能改派");
        }
        task.setAssignee(assignee);
        this.updateById(task);
    }

    /**
     * 将过期未执行的待办任务自动标记为「已逾期」。
     * 此前 OVERDUE 状态存在但无人写入，是僵尸状态（借鉴 CMMS 的预防性维护合规机制）。
     */
    private void markOverdue() {
        this.update(new LambdaUpdateWrapper<InspectionTask>()
                .eq(InspectionTask::getStatus, "PENDING")
                .lt(InspectionTask::getPlanDate, LocalDate.now())
                .set(InspectionTask::getStatus, "OVERDUE"));
    }

    private InspectionTask require(Long taskId) {
        InspectionTask task = this.getById(taskId);
        if (task == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "巡检任务不存在：" + taskId);
        }
        return task;
    }

    private synchronized String nextNo() {
        String prefix = "IT-" + LocalDate.now().format(NO_FMT) + "-";
        InspectionTask last = this.getOne(new LambdaQueryWrapper<InspectionTask>()
                .likeRight(InspectionTask::getTaskNo, prefix)
                .orderByDesc(InspectionTask::getTaskNo)
                .last("LIMIT 1"), false);
        return SequenceNo.next(prefix, last == null ? null : last.getTaskNo());
    }

    /** 按设备类型生成默认巡检项清单（JSON 数组字符串）。 */
    private String defaultChecklist(String deviceType) {
        List<String> items = new ArrayList<>();
        items.add("外观检查");
        items.add("温升/红外测温");
        items.add("声音与振动");
        if ("TRANSFORMER".equals(deviceType)) {
            items.add("油位/绕组温度");
        } else if ("SWITCHGEAR".equals(deviceType)) {
            items.add("分合闸位置与机械连锁");
        } else if ("METER".equals(deviceType)) {
            items.add("读取有功/无功读数");
            items.add("三相电流平衡");
        } else {
            items.add("连接部位检查");
        }
        return items.stream().map(i -> "\"" + i + "\"").collect(Collectors.joining(",", "[", "]"));
    }
}