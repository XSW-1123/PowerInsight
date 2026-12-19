package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.service.EnvService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 动力环境（动环）监控：温湿度/烟感/水浸/门禁 + 联动策略。
 */
@RestController
@RequestMapping("/env")
public class EnvController {

    private final EnvService envService;

    public EnvController(EnvService envService) {
        this.envService = envService;
    }

    /** 各配电房环境实时状态。 */
    @GetMapping("/status")
    public Result<Map<String, Object>> status() {
        return Result.success(envService.status());
    }

    /** 房间 24h 温湿度曲线。 */
    @GetMapping("/curve")
    public Result<Map<String, Object>> curve(@RequestParam("room") String room) {
        return Result.success(envService.curve(room));
    }

    /** 联动策略与今日联动日志。 */
    @GetMapping("/linkage")
    public Result<Map<String, Object>> linkage() {
        return Result.success(envService.linkage());
    }
}
