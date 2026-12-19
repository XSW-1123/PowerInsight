package com.njit.powerinsight.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.Device;
import com.njit.powerinsight.service.DeviceService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import java.util.Map;

/**
 * 设备台账管理接口（对应功能模块 1）。
 */
@RestController
@RequestMapping("/device")
public class DeviceController {

    private final DeviceService deviceService;

    public DeviceController(DeviceService deviceService) {
        this.deviceService = deviceService;
    }

    @GetMapping("/page")
    public Result<Page<Device>> page(@RequestParam(required = false) String keyword,
                                     @RequestParam(required = false) String deviceType,
                                     @RequestParam(required = false) String roomCode,
                                     @RequestParam(defaultValue = "1") long pageNum,
                                     @RequestParam(defaultValue = "10") long pageSize) {
        return Result.success(deviceService.pageDevices(keyword, deviceType, roomCode, pageNum, pageSize));
    }

    @GetMapping("/{id}")
    public Result<Device> detail(@PathVariable Long id) {
        Device device = deviceService.getById(id);
        if (device == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "设备不存在：" + id);
        }
        return Result.success(device);
    }

    /** 设备履历聚合：缺陷 / 工单 / 巡检记录一次拉齐（替代前端假聚合）。 */
    @GetMapping("/{id}/profile")
    public Result<Map<String, Object>> profile(@PathVariable Long id) {
        return Result.success(deviceService.profile(id));
    }

    @PostMapping
    public Result<Device> create(@RequestBody @Valid Device device, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(deviceService.create(device));
    }

    @PutMapping
    public Result<Void> update(@RequestBody @Valid Device device, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        deviceService.update(device);
        return Result.success();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id, HttpServletRequest request) {
        // 删除台账影响关联单据追溯，仅管理员可执行
        AuthContext.requireRole(request, "ADMIN");
        deviceService.removeChecked(id);
        return Result.success();
    }

    /** 批量导入真实设备台账（CSV 文本），返回新增/更新/失败统计。仅管理员可执行。 */
    @PostMapping("/import")
    public Result<Map<String, Object>> importCsv(@RequestBody Map<String, String> body, HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN");
        return Result.success(deviceService.importCsv(body.get("csv")));
    }
}