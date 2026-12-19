package com.njit.powerinsight.config;

/** 请求来源与安全事件分类的公共方法。 */
public final class SecurityRequestUtils {

    private SecurityRequestUtils() {
    }

    public static String eventType(String path, String method, int status) {
        if (status == 401 || status == 403) return "SECURITY";
        String p = path == null ? "" : path;
        if (p.endsWith("/auth/login")) return "LOGIN";
        if (p.endsWith("/auth/logout")) return "LOGOUT";
        return "GET".equalsIgnoreCase(method) ? "READ" : "WRITE";
    }

    /** 审计正文禁止出现密码、令牌、密钥等凭据。 */
    public static String sanitize(String body) {
        if (body == null || body.isEmpty()) return body;
        String safe = body.replaceAll(
                "(?i)(\"(?:[^\"]*token|password|passwd|authorization|secret|api[_-]?key|access[_-]?key|secret[_-]?key|phone|mobile|email|idcard|contact|employee[_-]?no|work[_-]?no)\"\\s*:\\s*\")[^\"]*(\")",
                "$1***$2");
        safe = safe.replaceAll("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+", "$1***");
        safe = safe.replaceAll("(?i)([?&](?:signature|token|access_token|api_key|secret)=)[^&]*", "$1***");
        return safe.length() > 4000 ? safe.substring(0, 4000) + "...[truncated]" : safe;
    }
}