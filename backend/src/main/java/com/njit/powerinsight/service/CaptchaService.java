package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.entity.LoginCaptcha;
import com.njit.powerinsight.mapper.LoginCaptchaMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 算术人机验证：在连续失败后启用，降低攻击者用少量请求锁死他人账号的收益。
 * 挑战一次性、5 分钟过期，数据库只保存答案哈希。
 */
@Service
public class CaptchaService {

    private final LoginCaptchaMapper mapper;
    private final SecureRandom random = new SecureRandom();

    public CaptchaService(LoginCaptchaMapper mapper) {
        this.mapper = mapper;
    }

    public Map<String, Object> create() {
        int a = random.nextInt(9) + 1;
        int b = random.nextInt(9) + 1;
        boolean add = random.nextBoolean();
        int answer = add ? a + b : Math.abs(a - b);
        String question = add ? (a + " + " + b + " = ?") : (Math.max(a, b) + " - " + Math.min(a, b) + " = ?");
        String id = UUID.randomUUID().toString();
        LoginCaptcha captcha = new LoginCaptcha();
        captcha.setId(id);
        captcha.setAnswerHash(hash(id, String.valueOf(answer)));
        captcha.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        captcha.setUsed(false);
        captcha.setCreatedAt(LocalDateTime.now().withNano(0));
        mapper.insert(captcha);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("captchaId", id);
        result.put("question", question);
        result.put("expiresInSeconds", 300);
        return result;
    }

    public boolean validate(String id, String answer) {
        if (id == null || answer == null || answer.trim().isEmpty()) return false;
        LoginCaptcha captcha = mapper.selectById(id);
        if (captcha == null || Boolean.TRUE.equals(captcha.getUsed())
                || captcha.getExpiresAt() == null || captcha.getExpiresAt().isBefore(LocalDateTime.now())) {
            return false;
        }
        boolean ok = MessageDigest.isEqual(
                captcha.getAnswerHash().getBytes(StandardCharsets.UTF_8),
                hash(id, answer.trim()).getBytes(StandardCharsets.UTF_8));
        if (ok) {
            captcha.setUsed(true);
            mapper.updateById(captcha);
        }
        return ok;
    }

    public void requireValid(String id, String answer) {
        if (!validate(id, answer)) {
            throw new BusinessException(ResultCode.CAPTCHA_REQUIRED, "验证码错误或已过期，请刷新后重试");
        }
    }

    private static String hash(String id, String answer) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((id + "|" + answer).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("验证码哈希失败", ex);
        }
    }
}