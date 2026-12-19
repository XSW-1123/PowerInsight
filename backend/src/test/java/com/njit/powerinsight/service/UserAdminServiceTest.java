package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.dto.UserReviewRequest;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.mapper.AuthTokenMapper;
import com.njit.powerinsight.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserAdminServiceTest {

    private UserMapper userMapper;
    private AuthTokenMapper tokenMapper;
    private UserAdminService service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        tokenMapper = mock(AuthTokenMapper.class);
        service = new UserAdminService(tokenMapper);
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
    }

    @Test
    void approve_pending_application_activates_with_reviewed_org_and_role() {
        User pending = new User();
        pending.setId(10L);
        pending.setRealName("王巡检");
        pending.setStatus("PENDING");
        pending.setRequestedRole("REPAIRER");
        when(userMapper.selectById(10L)).thenReturn(pending);

        UserReviewRequest request = new UserReviewRequest();
        request.setRole("REPAIRER");
        request.setOrgName("南京工程学院");
        request.setDepartment("配电运维中心");

        service.approve(10L, request, 1L);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        User saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo("ACTIVE");
        assertThat(saved.getRole()).isEqualTo("REPAIRER");
        assertThat(saved.getOrgName()).isEqualTo("南京工程学院");
        assertThat(saved.getApprovedBy()).isEqualTo(1L);
        assertThat(saved.getApprovedAt()).isNotNull();
    }

    @Test
    void admin_cannot_disable_own_account() {
        User admin = new User();
        admin.setId(1L);
        admin.setRole("ADMIN");
        admin.setStatus("ACTIVE");
        when(userMapper.selectById(1L)).thenReturn(admin);

        UserReviewRequest request = new UserReviewRequest();
        request.setReason("测试停用");

        assertThatThrownBy(() -> service.disable(1L, request, 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能停用当前登录的管理员");
        verify(userMapper, never()).updateById(any());
    }

    @Test
    void last_active_admin_cannot_be_disabled() {
        User onlyAdmin = new User();
        onlyAdmin.setId(2L);
        onlyAdmin.setRole("ADMIN");
        onlyAdmin.setStatus("ACTIVE");
        when(userMapper.selectById(2L)).thenReturn(onlyAdmin);
        when(userMapper.selectCount(any())).thenReturn(0L);

        UserReviewRequest request = new UserReviewRequest();
        request.setReason("岗位调动");

        assertThatThrownBy(() -> service.disable(2L, request, 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("至少保留一名在用管理员");
        verify(userMapper, never()).updateById(any());
    }

    @Test
    void role_change_revokes_all_existing_tokens() {
        User inspector = new User();
        inspector.setId(3L);
        inspector.setRole("INSPECTOR");
        inspector.setStatus("ACTIVE");
        when(userMapper.selectById(3L)).thenReturn(inspector);

        UserReviewRequest request = new UserReviewRequest();
        request.setRole("REPAIRER");

        service.changeRole(3L, request, 1L);

        assertThat(inspector.getRole()).isEqualTo("REPAIRER");
        verify(userMapper).updateById(inspector);
        verify(tokenMapper).revokeAllForUser(3L);
    }

    @Test
    void reject_pending_application_records_reason_and_revokes_sessions() {
        User pending = new User();
        pending.setId(4L);
        pending.setStatus("PENDING");
        when(userMapper.selectById(4L)).thenReturn(pending);

        UserReviewRequest request = new UserReviewRequest();
        request.setReason("工号与单位通讯录不一致");

        service.reject(4L, request);

        assertThat(pending.getStatus()).isEqualTo("REJECTED");
        assertThat(pending.getStatusReason()).contains("通讯录");
        verify(tokenMapper).revokeAllForUser(4L);
    }

    @Test
    void reset_password_returns_one_time_secret_and_revokes_sessions() {
        User active = new User();
        active.setId(5L);
        active.setStatus("ACTIVE");
        active.setRole("INSPECTOR");
        when(userMapper.selectById(5L)).thenReturn(active);

        Map<String, Object> result = service.resetPassword(5L, 1L);
        String temp = String.valueOf(result.get("temporaryPassword"));
        assertThat(temp).hasSizeGreaterThanOrEqualTo(12);
        assertThat(new BCryptPasswordEncoder().matches(temp, active.getPassword())).isTrue();
        assertThat(active.getPasswordChangedAt()).isNotNull();
        assertThat(active.getMustChangePassword()).isTrue();
        verify(userMapper).updateById(active);
        verify(tokenMapper).revokeAllForUser(5L);
    }

    @Test
    void admin_cannot_reset_own_password_through_user_management() {
        User admin = new User();
        admin.setId(1L);
        admin.setStatus("ACTIVE");
        admin.setRole("ADMIN");
        when(userMapper.selectById(1L)).thenReturn(admin);

        assertThatThrownBy(() -> service.resetPassword(1L, 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("账号安全");
    }
}