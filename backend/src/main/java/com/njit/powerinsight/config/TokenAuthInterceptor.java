package com.njit.powerinsight.config;

import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.service.AuthService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;

/**
 * 统一 Token 鉴权拦截器：所有业务接口默认需要登录（演示账号白名单见配置类）。
 *
 * <p>两条认证通道：
 * <ol>
 *   <li>浏览器用户：{@code Authorization: Bearer <token>}（登录接口下发）；
 *   <li>AI 微服务（Agent 工具调用）：{@code X-Service-Token: <serviceToken>}，
 *       与 {@code security.service-token} 配置一致，代表「系统级 Agent 身份」。
 * </ol>
 *
 * <p>此前「API 暂不强制校验令牌」导致业务接口裸奔（可直接增删设备），
 * 与「真实系统」的评分要求不符；本拦截器补齐后，前端 401 统一踢回登录页。
 */
@Component
public class TokenAuthInterceptor implements HandlerInterceptor {

    /** 认证通过后，把当前用户挂到请求属性，控制器经 AuthContext 读取。 */
    public static final String ATTR_USER = "pi.user";

    private final AuthService authService;

    @Value("${security.service-token:pi-service-demo-token}")
    private String serviceToken;

    public TokenAuthInterceptor(AuthService authService) {
        this.authService = authService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                             Object handler) throws Exception {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }

        // 通道 1：AI 微服务（Agent）的服务令牌
        String svcToken = request.getHeader("X-Service-Token");
        if (StringUtils.hasText(serviceToken) && StringUtils.hasText(svcToken)
                && java.security.MessageDigest.isEqual(
                serviceToken.getBytes(StandardCharsets.UTF_8), svcToken.getBytes(StandardCharsets.UTF_8))) {
            User agent = new User();
            agent.setId(0L);
            agent.setUsername("ai-agent");
            agent.setRealName("巡检 Agent");
            agent.setRole("AGENT");
            request.setAttribute(ATTR_USER, agent);
            return true;
        }

        // 通道 2：浏览器用户的 Bearer 令牌
        String auth = request.getHeader("Authorization");
        if (StringUtils.hasText(auth) && auth.startsWith("Bearer ")) {
            String token = auth.substring(7).trim();
            User user = authService.currentUser(token);
            if (user != null) {
                // 管理员重置后的临时密码：只允许访问 /auth/**（改密、MFA、退出），
                // 防止用户绕过前端提示直接调用业务接口。
                String path = request.getRequestURI();
                String context = request.getContextPath();
                if (StringUtils.hasText(context) && path.startsWith(context)) {
                    path = path.substring(context.length());
                }
                if (Boolean.TRUE.equals(user.getMustChangePassword()) && !path.startsWith("/auth/")) {
                    return reject(response, 403, "请先修改管理员重置的临时密码");
                }
                request.setAttribute(ATTR_USER, user);
                return true;
            }
        }
        return reject(response, 401, "未登录或会话已过期");
    }

    /** 统一 401/403 响应（与 Result 信封结构一致）。 */
    private boolean reject(HttpServletResponse response, int status, String message) throws Exception {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        byte[] body = ("{\"code\":" + status + ",\"message\":\"" + message + "\",\"data\":null}")
                .getBytes(StandardCharsets.UTF_8);
        response.getOutputStream().write(body);
        return false;
    }
}
