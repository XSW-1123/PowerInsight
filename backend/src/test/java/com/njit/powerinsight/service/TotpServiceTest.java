package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TotpServiceTest {

    private final TotpService totp = new TotpService();

    @Test
    void matches_rfc6238_sha1_vector_at_59_seconds() {
        // RFC 6238 附录 B，密钥 Base32 编码；8 位结果 94287082 -> 6 位 287082
        String secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";
        assertThat(totp.codeForStep(secret, 1)).isEqualTo("287082");
    }

    @Test
    void base32_round_trip_and_secret_length() {
        byte[] raw = "12345678901234567890".getBytes();
        String encoded = TotpService.base32Encode(raw);
        assertThat(TotpService.base32Decode(encoded)).isEqualTo(raw);
        assertThat(totp.generateSecret()).hasSizeGreaterThanOrEqualTo(32);
    }

    @Test
    void password_policy_uses_length_and_blocklist_not_composition_rules() {
        assertThatThrownBy(() -> AuthService.validateNewPassword("short1A!"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("12");
        assertThatThrownBy(() -> AuthService.validateNewPassword("Password123456"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("弱口令");
        assertThatThrownBy(() -> AuthService.validateNewPassword("Grid@Ops2026Secure", "grid"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("用户名");
        assertThatCode(() -> AuthService.validateNewPassword("alllowercase1"))
                .doesNotThrowAnyException();
        assertThatCode(() -> AuthService.validateNewPassword("Grid@Ops2026Secure", "inspector", "张巡检", "南京工程学院"))
                .doesNotThrowAnyException();
        StringBuilder longPassword = new StringBuilder("A1!");
        for (int i = 0; i < 70; i++) longPassword.append('x');
        String tooLong = longPassword.toString();
        assertThatThrownBy(() -> AuthService.validateNewPassword(tooLong))
                .isInstanceOf(BusinessException.class).hasMessageContaining("72");
    }
}