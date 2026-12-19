package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.config.ClientIpResolver;
import com.njit.powerinsight.dto.RegisterRequest;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.service.AuthService;
import com.njit.powerinsight.service.CaptchaService;
import com.njit.powerinsight.service.LoginRateLimitService;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.Map;

/**
 * 鉴权接口：登录 / 当前身份 / 退出 / 验证码 / MFA / 改密。
 *
 * <p>登录同时按账号和来源 IP 限流；连续失败 3 次后要求一次性人机验证，
 * 验证码错误不增加密码失败计数，避免被用来锁死他人账号。
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final LoginRateLimitService loginRateLimitService;
    private final ClientIpResolver clientIpResolver;
    private final CaptchaService captchaService;

    public AuthController(AuthService authService, LoginRateLimitService loginRateLimitService,
                          ClientIpResolver clientIpResolver, CaptchaService captchaService) {
        this.authService = authService;
        this.loginRateLimitService = loginRateLimitService;
        this.clientIpResolver = clientIpResolver;
        this.captchaService = captchaService;
    }

    @PostMapping("/login")
    public Result<AuthService.LoginResult> login(@RequestBody Map<String, String> body,
                                                 HttpServletRequest request) {
        String username = body.get("username");
        String password = body.get("password");
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "用户名与密码不能为空");
        }
        String ip = clientIpResolver.resolve(request);
        loginRateLimitService.checkAllowed(ip, username);
        if (loginRateLimitService.captchaRequired(ip, username)) {
            String captchaId = body.get("captchaId");
            String captchaAnswer = body.get("captchaAnswer");
            if (captchaId == null || captchaAnswer == null) {
                throw new BusinessException(ResultCode.CAPTCHA_REQUIRED, "登录失败次数较多，请完成人机验证");
            }
            captchaService.requireValid(captchaId, captchaAnswer);
        }
        try {
            AuthService.LoginResult result = authService.login(username, password, body.get("otpCode"), ip);
            loginRateLimitService.recordSuccess(username);
            return Result.success(result);
        } catch (BusinessException ex) {
            // 仅真实密码/动态码错误计数；缺少 MFA 或人机验证不能用来锁死账号。
            if (ex.getCode() == ResultCode.PARAM_ERROR.getCode()) {
                loginRateLimitService.recordFailure(ip, username);
            }
            throw ex;
        }
    }

    /**
     * 实名注册申请：所有申请必须完成人机验证并进入待审批状态。
     * 这里不签发令牌，因此无法通过“注册”绕过管理员核验。
     */
    @PostMapping("/register")
    public Result<Map<String, Object>> register(@RequestBody RegisterRequest body) {
        if (body == null || body.getCaptchaId() == null || body.getCaptchaAnswer() == null) {
            throw new BusinessException(ResultCode.CAPTCHA_REQUIRED, "注册前请完成人机验证");
        }
        captchaService.requireValid(body.getCaptchaId(), body.getCaptchaAnswer());
        return Result.success(authService.register(body));
    }

    /** 无状态的算术挑战；答案只存哈希，5 分钟过期且一次性。 */
    @GetMapping("/captcha")
    public Result<Map<String, Object>> captcha() {
        return Result.success(captchaService.create());
    }

    @GetMapping("/me")
    public Result<Map<String, Object>> me(@RequestHeader(value = "Authorization", required = false) String token) {
        User user = authService.currentUser(stripBearer(token));
        if (user == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        return Result.success(authService.sessionProfile(user));
    }

    @PostMapping("/logout")
    public Result<Void> logout(@RequestHeader(value = "Authorization", required = false) String token) {
        authService.logout(stripBearer(token));
        return Result.success();
    }

    @GetMapping("/mfa/status")
    public Result<Map<String, Object>> mfaStatus(@RequestHeader(value = "Authorization", required = false) String token) {
        return Result.success(authService.mfaStatus(requireUser(token).getId()));
    }

    @PostMapping("/mfa/setup")
    public Result<Map<String, Object>> setupMfa(@RequestHeader(value = "Authorization", required = false) String token,
                                                @RequestBody Map<String, String> body) {
        return Result.success(authService.setupMfa(requireUser(token).getId(), body.get("password")));
    }

    @PostMapping("/mfa/enable")
    public Result<Void> enableMfa(@RequestHeader(value = "Authorization", required = false) String token,
                                  @RequestBody Map<String, String> body) {
        authService.enableMfa(requireUser(token).getId(), body.get("otpCode"));
        return Result.success();
    }

    @PostMapping("/mfa/disable")
    public Result<Void> disableMfa(@RequestHeader(value = "Authorization", required = false) String token,
                                   @RequestBody Map<String, String> body) {
        authService.disableMfa(requireUser(token).getId(), body.get("password"), body.get("otpCode"));
        return Result.success();
    }

    @PostMapping("/change-password")
    public Result<Void> changePassword(@RequestHeader(value = "Authorization", required = false) String token,
                                       @RequestBody Map<String, String> body) {
        authService.changePassword(requireUser(token).getId(), body.get("oldPassword"), body.get("newPassword"));
        return Result.success();
    }

    private User requireUser(String token) {
        User user = authService.currentUser(stripBearer(token));
        if (user == null) throw new BusinessException(ResultCode.UNAUTHORIZED);
        return user;
    }

    private static String stripBearer(String token) {
        if (token != null && token.startsWith("Bearer ")) {
            return token.substring(7);
        }
        return token;
    }
}