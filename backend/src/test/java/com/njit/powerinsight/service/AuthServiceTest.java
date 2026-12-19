package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.dto.RegisterRequest;
import com.njit.powerinsight.entity.AuthToken;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.mapper.AuthTokenMapper;
import com.njit.powerinsight.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    @Test
    void login_persists_only_hash_and_token_survives_service_restart() {
        UserMapper userMapper = mock(UserMapper.class);
        AuthTokenMapper tokenMapper = mock(AuthTokenMapper.class);
        AuthService service = new AuthService(tokenMapper, new TotpService());
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
        User user = new User();
        user.setId(1L);
        user.setUsername("admin");
        user.setRealName("系统管理员");
        user.setRole("ADMIN");
        user.setPassword(new BCryptPasswordEncoder().encode("admin123"));
        when(userMapper.selectList(any())).thenReturn(java.util.List.of(user));

        AuthService.LoginResult login = service.login("admin", "admin123", null);
        ArgumentCaptor<AuthToken> captor = ArgumentCaptor.forClass(AuthToken.class);
        verify(tokenMapper).insert(captor.capture());
        AuthToken saved = captor.getValue();
        assertThat(saved.getTokenHash()).hasSize(64).isNotEqualTo(login.getToken());
        assertThat(saved.getExpiresAt()).isAfter(LocalDateTime.now());

        AuthToken persisted = new AuthToken();
        persisted.setUserId(1L);
        persisted.setTokenHash(saved.getTokenHash());
        persisted.setRevoked(false);
        persisted.setExpiresAt(LocalDateTime.now().plusHours(1));
        when(tokenMapper.selectOne(any())).thenReturn(persisted);
        when(userMapper.selectById(1L)).thenReturn(user);
        assertThat(service.currentUser(login.getToken()).getUsername()).isEqualTo("admin");

        service.logout(login.getToken());
        assertThat(persisted.getRevoked()).isTrue();
        assertThat(service.currentUser(login.getToken())).isNull();
    }

    @Test
    void token_hash_is_deterministic_and_not_reversible_text() {
        assertThat(AuthService.hash("abc")).isEqualTo(AuthService.hash("abc"));
        assertThat(AuthService.hash("abc")).hasSize(64).doesNotContain("abc");
    }

    @Test
    void registration_creates_pending_account_without_issuing_token() {
        UserMapper userMapper = mock(UserMapper.class);
        AuthTokenMapper tokenMapper = mock(AuthTokenMapper.class);
        AuthService service = new AuthService(tokenMapper, new TotpService());
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
        when(userMapper.selectCount(any())).thenReturn(0L);

        RegisterRequest request = new RegisterRequest();
        request.setUsername("newinspector");
        request.setPassword("Grid@Ops2026Secure");
        request.setConfirmPassword("Grid@Ops2026Secure");
        request.setRealName("王巡检");
        request.setPhone("13900001234");
        request.setOrgName("南京工程学院");
        request.setDepartment("配电运维中心");
        request.setEmployeeNo("NJIT-2026");
        request.setRequestedRole("INSPECTOR");

        java.util.Map<String, Object> result = service.register(request);
        assertThat(result.get("status")).isEqualTo("PENDING");

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo("PENDING");
        assertThat(saved.getRole()).isEqualTo("INSPECTOR");
        assertThat(saved.getPassword()).startsWith("$2");
        assertThat(saved.getPassword()).isNotEqualTo("Grid@Ops2026Secure");
        verify(tokenMapper, never()).insert(any());
    }

    @Test
    void pending_account_cannot_login_even_with_correct_password() {
        UserMapper userMapper = mock(UserMapper.class);
        AuthTokenMapper tokenMapper = mock(AuthTokenMapper.class);
        AuthService service = new AuthService(tokenMapper, new TotpService());
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
        User user = new User();
        user.setId(2L);
        user.setUsername("pending");
        user.setRole("INSPECTOR");
        user.setStatus("PENDING");
        user.setPassword(new BCryptPasswordEncoder().encode("Grid@Ops2026Secure"));
        when(userMapper.selectList(any())).thenReturn(java.util.List.of(user));

        assertThatThrownBy(() -> service.login("pending", "Grid@Ops2026Secure", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("等待管理员实名审批");
        verify(tokenMapper, never()).insert(any());
    }

    @Test
    void disabled_account_token_is_rejected_immediately() {
        UserMapper userMapper = mock(UserMapper.class);
        AuthTokenMapper tokenMapper = mock(AuthTokenMapper.class);
        AuthService service = new AuthService(tokenMapper, new TotpService());
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
        AuthToken persisted = new AuthToken();
        persisted.setUserId(3L);
        persisted.setTokenHash(AuthService.hash("token"));
        persisted.setRevoked(false);
        persisted.setExpiresAt(LocalDateTime.now().plusHours(1));
        User user = new User();
        user.setId(3L);
        user.setStatus("DISABLED");
        when(tokenMapper.selectOne(any())).thenReturn(persisted);
        when(userMapper.selectById(3L)).thenReturn(user);

        assertThat(service.currentUser("token")).isNull();
    }
}
