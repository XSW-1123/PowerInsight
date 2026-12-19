package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.PageParams;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.entity.Defect;
import com.njit.powerinsight.entity.InspectionTask;
import com.njit.powerinsight.entity.WorkOrder;
import com.njit.powerinsight.mapper.DefectMapper;
import com.njit.powerinsight.mapper.InspectionTaskMapper;
import com.njit.powerinsight.mapper.WorkOrderMapper;
import com.njit.powerinsight.entity.Device;
import com.njit.powerinsight.mapper.DeviceMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 设备台账服务。
 */
@Service
public class DeviceService extends ServiceImpl<DeviceMapper, Device> {

    private final DefectMapper defectMapper;
    private final WorkOrderMapper workOrderMapper;
    private final InspectionTaskMapper inspectionTaskMapper;

    public DeviceService(DefectMapper defectMapper, WorkOrderMapper workOrderMapper,
                         InspectionTaskMapper inspectionTaskMapper) {
        this.defectMapper = defectMapper;
        this.workOrderMapper = workOrderMapper;
        this.inspectionTaskMapper = inspectionTaskMapper;
    }

    /** 分页查询设备台账。 */
    public Page<Device> pageDevices(String keyword, String deviceType, String roomCode, long pageNum, long pageSize) {
        pageNum = PageParams.pageNum(pageNum);
        pageSize = PageParams.pageSize(pageSize);
        LambdaQueryWrapper<Device> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(Device::getDeviceName, keyword).or().like(Device::getDeviceCode, keyword));
        }
        if (StringUtils.hasText(deviceType)) {
            wrapper.eq(Device::getDeviceType, deviceType);
        }
        if (StringUtils.hasText(roomCode)) {
            wrapper.eq(Device::getRoomCode, roomCode);
        }
        wrapper.orderByDesc(Device::getUpdateTime);
        return this.page(new Page<>(pageNum, pageSize), wrapper);
    }

    /** 按设备编号查询（编号唯一）。 */
    public Device getByCode(String deviceCode) {
        return this.getOne(new LambdaQueryWrapper<Device>().eq(Device::getDeviceCode, deviceCode), false);
    }

    /** 新增设备，自动计算下次巡检日期。 */
    public Device create(Device device) {
        if (StringUtils.hasText(device.getDeviceCode()) && getByCode(device.getDeviceCode()) != null) {
            throw new BusinessException("设备编号已存在：" + device.getDeviceCode());
        }
        if (device.getNextInspectDate() == null) {
            device.setNextInspectDate(nextInspectDate(device.getInspectCycleDays()));
        }
        this.save(device);
        return device;
    }

    /** 由巡检周期推导下次巡检日期（未设置周期时默认 30 天）。 */
    static LocalDate nextInspectDate(Integer cycleDays) {
        return LocalDate.now().plusDays(cycleDays == null ? 30 : cycleDays);
    }

    /**
     * 删除设备前检查关联数据：存在缺陷/工单/巡检记录时拒绝删除，
     * 避免历史单据的设备引用悬空（此前删除后详情页显示「设备#N」）。
     */
    public void removeChecked(Long id) {
        Device device = this.getById(id);
        if (device == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "设备不存在：" + id);
        }
        long defectCount = defectMapper.selectCount(
                new LambdaQueryWrapper<Defect>().eq(Defect::getDeviceId, id));
        long orderCount = workOrderMapper.selectCount(
                new LambdaQueryWrapper<WorkOrder>().eq(WorkOrder::getDeviceId, id));
        long taskCount = inspectionTaskMapper.selectCount(
                new LambdaQueryWrapper<InspectionTask>().eq(InspectionTask::getDeviceId, id));
        if (defectCount + orderCount + taskCount > 0) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "该设备存在关联记录（缺陷 " + defectCount + " / 工单 " + orderCount
                            + " / 巡检 " + taskCount + "），不能删除");
        }
        this.removeById(id);
    }

    /** 更新设备，校验设备编号唯一性。 */
    public void update(Device device) {
        if (device.getId() == null) {
            throw new BusinessException("设备 ID 不能为空");
        }
        if (StringUtils.hasText(device.getDeviceCode())) {
            Device exist = getByCode(device.getDeviceCode());
            if (exist != null && !exist.getId().equals(device.getId())) {
                throw new BusinessException("设备编号已存在：" + device.getDeviceCode());
            }
        }
        this.updateById(device);
    }

    /** 设备类型中文 → 枚举：真实台账（Excel/CSV 导出）多用中文，导入时归一。 */
    static String normalizeType(String raw) {
        String v = raw == null ? "" : raw.trim();
        if (v.isEmpty()) {
            return "TRANSFORMER";
        }
        switch (v) {
            case "变压器":
            case "干式变压器":
            case "油浸变压器":
                return "TRANSFORMER";
            case "开关柜":
            case "高压开关柜":
            case "环网柜":
                return "SWITCHGEAR";
            case "计量表":
            case "电表":
            case "电能表":
                return "METER";
            case "配电柜":
            case "低压柜":
                return "CABINET";
            default:
                return v.toUpperCase();
        }
    }

    /**
     * 导入真实设备台账（CSV）。列顺序：
     * 设备编号,设备名称,设备类型,位置,配电房,额定参数,健康度,巡检周期(天)。
     *
     * <p>编号已存在则更新、否则新增，返回新增/更新/失败统计与逐行错误，
     * 支撑「真实工程数据来源可追溯」——评委可导入真实台账复核。
     */
    public Map<String, Object> importCsv(String csv) {
        Map<String, Object> result = new HashMap<>();
        List<String> errors = new ArrayList<>();
        int created = 0;
        int updated = 0;
        if (csv == null || csv.trim().isEmpty()) {
            result.put("created", 0);
            result.put("updated", 0);
            result.put("failed", 1);
            result.put("errors", List.of("CSV 内容为空"));
            return result;
        }
        String[] lines = csv.replace("\uFEFF", "").split("\\r?\\n");
        int start = 0;
        if (lines.length > 0 && (lines[0].contains("设备编号") || lines[0].toLowerCase().contains("devicecode"))) {
            start = 1;
        }
        for (int i = start; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] c = line.split(",", -1);
            if (c.length < 2 || !StringUtils.hasText(c[0])) {
                errors.add("第 " + (i + 1) + " 行：缺少设备编号/名称");
                continue;
            }
            try {
                Device exist = getByCode(c[0].trim());
                Device d = exist != null ? exist : new Device();
                d.setDeviceCode(c[0].trim());
                d.setDeviceName(c.length > 1 && StringUtils.hasText(c[1]) ? c[1].trim() : c[0].trim());
                d.setDeviceType(c.length > 2 ? normalizeType(c[2]) : "TRANSFORMER");
                if (c.length > 3 && StringUtils.hasText(c[3])) {
                    d.setLocation(c[3].trim());
                }
                if (c.length > 4 && StringUtils.hasText(c[4])) {
                    d.setRoomCode(c[4].trim());
                }
                if (c.length > 5 && StringUtils.hasText(c[5])) {
                    d.setRatedParams(c[5].trim());
                }
                if (c.length > 6 && StringUtils.hasText(c[6])) {
                    int h = Integer.parseInt(c[6].trim());
                    d.setHealthScore(Math.max(0, Math.min(100, h)));
                }
                if (c.length > 7 && StringUtils.hasText(c[7])) {
                    d.setInspectCycleDays(Integer.parseInt(c[7].trim()));
                }
                if (d.getNextInspectDate() == null) {
                    d.setNextInspectDate(nextInspectDate(d.getInspectCycleDays()));
                }
                if (exist != null) {
                    this.updateById(d);
                    updated++;
                } else {
                    this.save(d);
                    created++;
                }
            } catch (Exception e) {
                errors.add("第 " + (i + 1) + " 行：" + e.getMessage());
            }
        }
        result.put("created", created);
        result.put("updated", updated);
        result.put("failed", errors.size());
        result.put("errors", errors);
        return result;
    }

    /**
     * 设备履历聚合：设备详情 + 最近 20 条缺陷/工单/巡检记录（数据库端过滤分页，
     * 替代前端「拉全量再 filter」的假聚合，数据量增长后依然稳定）。
     */
    public Map<String, Object> profile(Long id) {
        Device device = this.getById(id);
        if (device == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "设备不存在：" + id);
        }
        List<Defect> defects = defectMapper.selectList(new LambdaQueryWrapper<Defect>()
                .eq(Defect::getDeviceId, id).orderByDesc(Defect::getCreateTime).last("LIMIT 20"));
        List<WorkOrder> orders = workOrderMapper.selectList(new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getDeviceId, id).orderByDesc(WorkOrder::getCreateTime).last("LIMIT 20"));
        List<InspectionTask> tasks = inspectionTaskMapper.selectList(new LambdaQueryWrapper<InspectionTask>()
                .eq(InspectionTask::getDeviceId, id).orderByDesc(InspectionTask::getCreateTime).last("LIMIT 20"));
        Map<String, Object> data = new HashMap<>();
        data.put("device", device);
        data.put("defects", defects);
        data.put("workOrders", orders);
        data.put("inspections", tasks);
        return data;
    }
}