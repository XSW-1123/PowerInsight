package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.PageParams;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.common.SequenceNo;
import com.njit.powerinsight.entity.Defect;
import com.njit.powerinsight.entity.Device;
import com.njit.powerinsight.entity.WorkOrder;
import com.njit.powerinsight.mapper.DefectMapper;
import com.njit.powerinsight.mapper.DeviceMapper;
import com.njit.powerinsight.mapper.WorkOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 缺陷服务：承载 AI 缺陷识别结果落库、缺陷统计、相似历史缺陷检索。
 */
@Service
public class DefectService extends ServiceImpl<DefectMapper, Defect> {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final DeviceMapper deviceMapper;
    private final WorkOrderMapper workOrderMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private NotificationService notificationService;

    public DefectService(DeviceMapper deviceMapper, WorkOrderMapper workOrderMapper) {
        this.deviceMapper = deviceMapper;
        this.workOrderMapper = workOrderMapper;
    }

    /**
     * 消缺时限（小时），依据《国家电网变电运维管理规定》与《电力用户智能配电站
     * 安全操作规范》：危急缺陷不超过 24 小时；严重缺陷不超过 1 周；
     * 可不停电处理的一般缺陷不超过 3 个月。
     */
    public static final Map<String, Integer> SLA_HOURS = Map.of(
            "CRITICAL", 24,
            "SERIOUS", 168,
            "GENERAL", 2160);

    /** 为缺陷填充消缺时限字段（瞬态，不落库）。 */
    public static void applySla(Defect d) {
        if (d == null || d.getCreateTime() == null) {
            return;
        }
        int hours = SLA_HOURS.getOrDefault(d.getDefectLevel(), SLA_HOURS.get("GENERAL"));
        LocalDateTime deadline = d.getCreateTime().plusHours(hours);
        d.setSlaHours(hours);
        d.setSlaDeadline(deadline);
        if ("CLOSED".equals(d.getStatus())) {
            d.setSlaOverdue(false);
            return;
        }
        long remaining = java.time.Duration.between(LocalDateTime.now(), deadline).toHours();
        d.setSlaRemainingHours(remaining);
        d.setSlaOverdue(remaining < 0);
    }

    /** 缺陷状态机：唯一合法流转路径，闭环后不可再变更。 */
    private static final Map<String, String> NEXT_STATUS = new HashMap<>();

    static {
        NEXT_STATUS.put("OPEN", "HANDLING");
        NEXT_STATUS.put("HANDLING", "CLOSED");
    }

    public Page<Defect> pageDefects(String defectLevel, String status, Long deviceId, long pageNum, long pageSize) {
        pageNum = PageParams.pageNum(pageNum);
        pageSize = PageParams.pageSize(pageSize);
        LambdaQueryWrapper<Defect> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(defectLevel)) {
            wrapper.eq(Defect::getDefectLevel, defectLevel);
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(Defect::getStatus, status);
        }
        if (deviceId != null) {
            wrapper.eq(Defect::getDeviceId, deviceId);
        }
        wrapper.orderByDesc(Defect::getCreateTime);
        Page<Defect> page = this.page(new Page<>(pageNum, pageSize), wrapper);
        page.getRecords().forEach(DefectService::applySla);
        return page;
    }

    /**
     * 保存 AI 识别产生的缺陷，自动生成缺陷编号。
     *
     * <p>编号生成与落库必须在同一同步块内完成：此前仅 nextNo() 加锁，
     * 并发下线程 A 尚未提交时线程 B 的 SELECT MAX 读到旧值，生成重复编号
     * 触发唯一键冲突（实测 15 并发上报 7~8 个 500）。
     */
    public synchronized Defect createFromAi(Defect defect) {
        if (!StringUtils.hasText(defect.getDefectType()) || !StringUtils.hasText(defect.getDescription())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "缺陷类型与客观描述不能为空");
        }
        if (defect.getDeviceId() != null && deviceMapper.selectById(defect.getDeviceId()) == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "关联设备不存在，无法登记缺陷");
        }
        defect.setDefectLevel(StringUtils.hasText(defect.getDefectLevel()) ? defect.getDefectLevel() : "GENERAL");
        if (!SLA_HOURS.containsKey(defect.getDefectLevel())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "缺陷等级仅支持 GENERAL/SERIOUS/CRITICAL");
        }
        String source = StringUtils.hasText(defect.getSource()) ? defect.getSource() : "AI";
        if (defect.getDeviceId() == null && !"MANUAL".equalsIgnoreCase(source)) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "未定位到设备台账的缺陷只能由人工核实后登记；AI/DEMO 来源禁止自动落库");
        }
        // 同一设备、同一缺陷类型仍有未闭环缺陷时复用原单，避免重复巡检/重试生成重复台账和重复派工。
        // 闭环后再次出现视为新缺陷，允许重新登记。
        if (defect.getDeviceId() != null && StringUtils.hasText(defect.getDefectType())) {
            Defect active = this.getOne(new LambdaQueryWrapper<Defect>()
                    .eq(Defect::getDeviceId, defect.getDeviceId())
                    .eq(Defect::getDefectType, defect.getDefectType())
                    .in(Defect::getStatus, java.util.Arrays.asList("OPEN", "HANDLING"))
                    .orderByDesc(Defect::getCreateTime)
                    .last("LIMIT 1"), false);
            if (active != null) {
                applySla(active);
                active.setDuplicate(true);
                return active;
            }
        }
        // 新登记缺陷一律从 OPEN 开始，外部请求不能伪造处理中或已闭环状态。
        defect.setStatus("OPEN");
        defect.setSource(source);
        defect.setDuplicate(false);
        defect.setDefectNo(nextNo());
        this.save(defect);
        if (notificationService != null) {
            notificationService.notifySafe("DEFECT",
                    "CRITICAL".equals(defect.getDefectLevel()) ? "CRITICAL" : "WARNING",
                    "新缺陷 " + defect.getDefectNo(),
                    defect.getDescription(), "ADMIN", null, "DEFECT", defect.getId());
        }
        return defect;
    }

    /** 状态流转：仅允许 OPEN→HANDLING→CLOSED，非法值或跳步直接拒绝。 */
    public void transitStatus(Long id, String target) {
        Defect defect = this.getById(id);
        if (defect == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "缺陷不存在：" + id);
        }
        String next = NEXT_STATUS.get(defect.getStatus());
        if (!StringUtils.hasText(target) || !target.equals(next)) {
            throw new BusinessException(ResultCode.CONFLICT, "缺陷状态不允许从 " + defect.getStatus() + " 变更为 " + target
                    + "（合法流转：OPEN→HANDLING→CLOSED）");
        }
        if ("CLOSED".equals(target)) {
            Long unfinished = workOrderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>()
                    .eq(WorkOrder::getDefectId, id).ne(WorkOrder::getStatus, "CLOSED"));
            if (unfinished != null && unfinished > 0) {
                throw new BusinessException(ResultCode.CONFLICT, "关联工单尚未验收，禁止直接关闭缺陷");
            }
        }
        defect.setStatus(target);
        this.updateById(defect);
    }

    /**
     * 相似历史缺陷检索：把「老师傅经验」沉淀成可检索的案例库。
     *
     * <p>真实价值（国网金坛「蜂巢」实测）：同类缺陷历史处置检索可将消缺时间
     * 从 3.5 小时压缩到 1.84 小时。评分维度：缺陷类型、同设备、同设备类型、
     * 描述文本重合度、是否已闭环（有完整处置经验）。
     *
     * @return 按相似度降序的案例列表（含处置建议与处置耗时）
     */
    public List<Map<String, Object>> similarDefects(Long id, int limit) {
        Defect target = this.getById(id);
        if (target == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "缺陷不存在：" + id);
        }
        Map<Long, Device> deviceCache = new HashMap<>();
        Device targetDevice = target.getDeviceId() == null ? null
                : deviceCache.computeIfAbsent(target.getDeviceId(), deviceMapper::selectById);
        String targetType = targetDevice == null ? null : targetDevice.getDeviceType();

        List<Map<String, Object>> result = new ArrayList<>();
        for (Defect candidate : this.list()) {
            if (Objects.equals(candidate.getId(), target.getId())) {
                continue;
            }
            Device candDevice = candidate.getDeviceId() == null ? null
                    : deviceCache.computeIfAbsent(candidate.getDeviceId(), deviceMapper::selectById);
            String candType = candDevice == null ? null : candDevice.getDeviceType();
            int score = similarityScore(target, targetType, candidate, candType);
            if (score < 25) {
                continue;
            }
            Map<String, Object> item = new HashMap<>();
            item.put("id", candidate.getId());
            item.put("defectNo", candidate.getDefectNo());
            item.put("deviceName", candDevice == null ? null : candDevice.getDeviceName());
            item.put("defectType", candidate.getDefectType());
            item.put("defectLevel", candidate.getDefectLevel());
            item.put("description", candidate.getDescription());
            item.put("suggestion", candidate.getSuggestion());
            item.put("status", candidate.getStatus());
            item.put("createTime", candidate.getCreateTime());
            item.put("score", score);
            if ("CLOSED".equals(candidate.getStatus())
                    && candidate.getCreateTime() != null && candidate.getUpdateTime() != null
                    && !candidate.getUpdateTime().isBefore(candidate.getCreateTime())) {
                item.put("closeHours", Math.round(java.time.Duration
                        .between(candidate.getCreateTime(), candidate.getUpdateTime()).toMinutes() / 6.0) / 10.0);
            }
            result.add(item);
        }
        result.sort(Comparator.comparingInt((Map<String, Object> m) -> (int) m.get("score")).reversed());
        return result.size() > limit ? result.subList(0, Math.max(limit, 1)) : result;
    }

    /** 案例相似度评分（纯函数，可单测）。 */
    public static int similarityScore(Defect a, String aDeviceType, Defect b, String bDeviceType) {
        int score = 0;
        if (Objects.equals(a.getDefectType(), b.getDefectType())) {
            score += 40;
        }
        if (a.getDeviceId() != null && a.getDeviceId().equals(b.getDeviceId())) {
            score += 30;
        }
        if (aDeviceType != null && aDeviceType.equals(bDeviceType)) {
            score += 15;
        }
        if (Objects.equals(a.getDefectLevel(), b.getDefectLevel())) {
            score += 5;
        }
        score += Math.min(25, textOverlap(a.getDescription(), b.getDescription()) * 5);
        if ("CLOSED".equals(b.getStatus())) {
            score += 5;
        }
        return score;
    }

    /** 中文二元组重合数量（无需分词依赖，确定性可解释）。 */
    static int textOverlap(String x, String y) {
        Set<String> bx = bigrams(x);
        Set<String> by = bigrams(y);
        if (bx.isEmpty() || by.isEmpty()) {
            return 0;
        }
        bx.retainAll(by);
        return bx.size();
    }

    private static Set<String> bigrams(String text) {
        Set<String> grams = new LinkedHashSet<>();
        if (!StringUtils.hasText(text)) {
            return grams;
        }
        String clean = text.replaceAll("[\\s，。、；：,.;:（）()\\[\\]【】]", "");
        for (int i = 0; i + 1 < clean.length(); i++) {
            grams.add(clean.substring(i, i + 2));
        }
        return grams;
    }

    /** 按缺陷类型统计数量（数据库 GROUP BY）。 */
    public Map<String, Long> countByType() {
        return toCountMap(baseMapper.countGroupByType(), "UNKNOWN");
    }

    /** 按缺陷等级统计数量（数据库 GROUP BY）。 */
    public Map<String, Long> countByLevel() {
        return toCountMap(baseMapper.countGroupByLevel(), "UNKNOWN");
    }

    /** 按处理状态统计数量（供看板待办角标）。 */
    public Map<String, Long> countByStatus() {
        return toCountMap(baseMapper.countGroupByStatus(), "UNKNOWN");
    }

    /** 最近 N 天缺陷趋势（数据库按日聚合 + 内存补零）。 */
    public List<Map<String, Object>> trendLastDays(int days) {
        LocalDate start = LocalDate.now().minusDays(Math.max(days - 1L, 0));
        Map<String, Long> dayMap = new HashMap<>();
        for (Map<String, Object> row : baseMapper.countGroupByDay(start.atStartOfDay())) {
            dayMap.put(String.valueOf(row.get("day")), toLong(row.get("cnt")));
        }
        List<Map<String, Object>> result = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            LocalDate day = start.plusDays(i);
            Map<String, Object> item = new HashMap<>();
            item.put("date", day.toString());
            item.put("count", dayMap.getOrDefault(day.toString(), 0L));
            result.add(item);
        }
        return result;
    }

    private Map<String, Long> toCountMap(List<Map<String, Object>> rows, String fallbackKey) {
        Map<String, Long> map = new HashMap<>();
        for (Map<String, Object> row : rows) {
            String key = row.get("name") == null ? fallbackKey : String.valueOf(row.get("name"));
            map.put(key, toLong(row.get("cnt")));
        }
        return map;
    }

    private long toLong(Object v) {
        return v instanceof Number ? ((Number) v).longValue() : 0L;
    }

    private synchronized String nextNo() {
        String prefix = "DF-" + LocalDate.now().format(NO_FMT) + "-";
        Defect last = this.getOne(new LambdaQueryWrapper<Defect>()
                .likeRight(Defect::getDefectNo, prefix)
                .orderByDesc(Defect::getDefectNo)
                .last("LIMIT 1"), false);
        return SequenceNo.next(prefix, last == null ? null : last.getDefectNo());
    }
}