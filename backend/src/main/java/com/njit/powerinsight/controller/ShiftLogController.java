package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.ShiftHandover;
import com.njit.powerinsight.service.ShiftHandoverService;
import com.njit.powerinsight.service.ShiftLogService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

/**
 * 交接班：当日运行摘要 + 双签记录。
 */
@RestController
@RequestMapping("/shift-log")
public class ShiftLogController {

    private final ShiftLogService shiftLogService;
    private final ShiftHandoverService shiftHandoverService;

    public ShiftLogController(ShiftLogService shiftLogService, ShiftHandoverService shiftHandoverService) {
        this.shiftLogService = shiftLogService;
        this.shiftHandoverService = shiftHandoverService;
    }

    /** 本班交接班日志（当日）。 */
    @GetMapping("/today")
    public Result<Map<String, Object>> today() {
        return Result.success(shiftLogService.today());
    }

    /** 交班人发起交接；接班人需用本人账号确认。 */
    @PostMapping("/handover")
    public Result<ShiftHandover> create(@RequestBody Map<String, String> body,
                                        HttpServletRequest request) {
        AuthContext.requireRole(request, "ADMIN", "INSPECTOR");
        return Result.success(shiftHandoverService.create(
                AuthContext.get(request), body.get("incomingName"), body.get("summary"),
                body.get("pendingItems"), body.get("safetyTools")));
    }

    @GetMapping("/handover/today")
    public Result<List<ShiftHandover>> handoversToday(HttpServletRequest request) {
        return Result.success(shiftHandoverService.listToday(AuthContext.get(request)));
    }

    /** 仅记录中的接班人本人可以签认。 */
    @PostMapping("/handover/{id}/accept")
    public Result<ShiftHandover> accept(@PathVariable Long id, HttpServletRequest request) {
        return Result.success(shiftHandoverService.accept(id, AuthContext.get(request)));
    }
}
