package com.njit.powerinsight.config;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.entity.User;

import javax.servlet.http.HttpServletRequest;
import java.util.Arrays;

/**
 * 当前登录用户的读取入口：由 {@link TokenAuthInterceptor} 写入请求属性。
 *
 * <p>控制器内做角色校验时使用 {@link #requireRole}，避免各处重复判断逻辑。
 */
public final class AuthContext {

    private AuthContext() {
    }

    public static User get(HttpServletRequest request) {
        Object user = request.getAttribute(TokenAuthInterceptor.ATTR_USER);
        return user instanceof User ? (User) user : null;
    }

    /** 角色校验：不满足时抛 403（无权限），与 401（未登录）区分。 */
    public static void requireRole(HttpServletRequest request, String... roles) {
        User user = get(request);
        // 拦截器负责认证；这里不能“放行 null”，否则任何漏配的路径都可绕过角色校验。
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        for (String role : roles) {
            if (role.equals(user.getRole())) {
                return;
            }
        }
        throw new BusinessException(ResultCode.FORBIDDEN,
                "权限不足，该操作需要角色：" + Arrays.toString(roles));
    }
}
