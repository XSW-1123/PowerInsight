package com.njit.powerinsight.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.njit.powerinsight.entity.AuditLog;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.service.AuditLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.WebUtils;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 全量业务请求审计：认证失败、读写、导入导出、配置变更均记录。
 *
 * <p>日志写入失败绝不能反向影响业务；只追加，管理端仅可查询。
 */
@Component
public class AuditLogInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuditLogInterceptor.class);
    public static final String ATTR_START = "pi.audit.start";
    public static final String ATTR_TRACE = "pi.audit.trace";

    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final ClientIpResolver clientIpResolver;

    public AuditLogInterceptor(AuditLogService auditLogService, ObjectMapper objectMapper,
                               ClientIpResolver clientIpResolver) {
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
        this.clientIpResolver = clientIpResolver;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        request.setAttribute(ATTR_START, System.currentTimeMillis());
        request.setAttribute(ATTR_TRACE, UUID.randomUUID().toString().replace("-", ""));
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        try {
            String path = request.getRequestURI();
            if (isIgnored(path)) return;
            AuditLog entry = new AuditLog();
            entry.setTraceId((String) request.getAttribute(ATTR_TRACE));
            User user = AuthContext.get(request);
            if (user != null) {
                entry.setUserId(user.getId());
                entry.setUsername(user.getUsername());
                entry.setRole(user.getRole());
            }
            int status = response.getStatus();
            entry.setStatusCode(status);
            entry.setSuccess(status < 400 && ex == null);
            entry.setEventType(SecurityRequestUtils.eventType(path, request.getMethod(), status));
            entry.setAction(request.getMethod() + " " + path);
            entry.setHttpMethod(request.getMethod());
            entry.setRequestPath(truncate(path, 500));
            entry.setQueryString(truncate(SecurityRequestUtils.sanitize(request.getQueryString()), 2000));
            entry.setClientIp(clientIpResolver.resolve(request));
            entry.setUserAgent(truncate(request.getHeader("User-Agent"), 500));
            entry.setRequestBody(SecurityRequestUtils.sanitize(cachedBody(request)));
            Object start = request.getAttribute(ATTR_START);
            entry.setDurationMs(start instanceof Long ? System.currentTimeMillis() - (Long) start : null);
            entry.setCreatedAt(LocalDateTime.now().withNano(0));
            if (entry.getUsername() == null) entry.setUsername(loginUsername(entry.getRequestBody()));
            auditLogService.append(entry);
        } catch (Exception auditError) {
            log.warn("审计日志写入失败（不影响业务请求）：{}", auditError.getMessage());
        }
    }

    private static boolean isIgnored(String path) {
        return path == null || path.startsWith("/api/demo/")
                || path.contains("/swagger-ui") || path.startsWith("/api/v3/api-docs")
                || path.equals("/api/dashboard/health");
    }

    private static String cachedBody(HttpServletRequest request) {
        ContentCachingRequestWrapper wrapper = WebUtils.getNativeRequest(request, ContentCachingRequestWrapper.class);
        if (wrapper == null) return null;
        byte[] data = wrapper.getContentAsByteArray();
        if (data.length == 0) return null;
        try {
            return new String(data, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }

    private String loginUsername(String body) {
        if (body == null || !body.trim().startsWith("{")) return null;
        try {
            JsonNode node = objectMapper.readTree(body);
            JsonNode username = node.get("username");
            return username == null ? null : truncate(username.asText(), 64);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max) + "...[truncated]";
    }
}