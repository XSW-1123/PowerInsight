package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.config.AuthContext;
import com.njit.powerinsight.entity.Notification;
import com.njit.powerinsight.service.NotificationService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/notification")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping("/my")
    public Result<List<Notification>> my(@RequestParam(defaultValue = "false") boolean unreadOnly,
                                         HttpServletRequest request) {
        return Result.success(notificationService.my(AuthContext.get(request), unreadOnly));
    }

    @GetMapping("/unread-count")
    public Result<Map<String, Object>> unread(HttpServletRequest request) {
        return Result.success(Map.of("count", notificationService.unread(AuthContext.get(request))));
    }

    @PostMapping("/{id}/read")
    public Result<Void> read(@PathVariable Long id, HttpServletRequest request) {
        notificationService.markRead(id, AuthContext.get(request));
        return Result.success();
    }
}