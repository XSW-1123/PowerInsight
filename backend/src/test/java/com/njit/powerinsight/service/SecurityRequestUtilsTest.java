package com.njit.powerinsight.service;

import com.njit.powerinsight.config.SecurityRequestUtils;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityRequestUtilsTest {

    @Test
    void audit_body_masks_password_token_and_bearer() {
        String raw = "{\"username\":\"admin\",\"password\":\"admin123\",\"accessToken\":\"abc.def\"}";
        String safe = SecurityRequestUtils.sanitize(raw);
        assertThat(safe).contains("admin").doesNotContain("admin123").doesNotContain("abc.def");
        assertThat(SecurityRequestUtils.sanitize("Authorization: Bearer secret-value"))
                .doesNotContain("secret-value");
        assertThat(SecurityRequestUtils.sanitize("expires=1899999999&signature=capability-secret"))
                .doesNotContain("capability-secret").contains("signature=***");
        String identity = SecurityRequestUtils.sanitize(
                "{\"phone\":\"13800000001\",\"email\":\"a@b.cn\",\"employeeNo\":\"NJIT-0001\"}");
        assertThat(identity).doesNotContain("13800000001").doesNotContain("a@b.cn").doesNotContain("NJIT-0001");
    }

    @Test
    void login_rate_limit_keys_never_contain_plain_account_or_ip() {
        String account = LoginRateLimitService.accountKey("Admin@example.edu");
        String ip = LoginRateLimitService.ipKey("192.168.1.10");
        assertThat(account).startsWith("ACC:").doesNotContain("Admin").hasSize(68);
        assertThat(ip).startsWith("IP:").doesNotContain("192.168").hasSize(67);
    }

    @Test
    void security_event_classification_covers_login_and_denials() {
        assertThat(SecurityRequestUtils.eventType("/api/auth/login", "POST", 200)).isEqualTo("LOGIN");
        assertThat(SecurityRequestUtils.eventType("/api/auth/logout", "POST", 200)).isEqualTo("LOGOUT");
        assertThat(SecurityRequestUtils.eventType("/api/device/page", "GET", 401)).isEqualTo("SECURITY");
        assertThat(SecurityRequestUtils.eventType("/api/device", "POST", 200)).isEqualTo("WRITE");
        assertThat(SecurityRequestUtils.eventType("/api/device/page", "GET", 200)).isEqualTo("READ");
    }
}