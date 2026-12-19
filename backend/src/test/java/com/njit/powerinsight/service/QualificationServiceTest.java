package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.entity.Qualification;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.mapper.QualificationMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class QualificationServiceTest {
    private QualificationService service;
    private User user;

    @BeforeEach
    void setUp() {
        QualificationMapper mapper = mock(QualificationMapper.class);
        service = new QualificationService();
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        user = new User();
        user.setId(2L);
        user.setRole("INSPECTOR");
    }

    private Qualification row(String verification, LocalDate until) {
        Qualification q = new Qualification();
        q.setUserId(2L);
        q.setQualificationType("HIGH_VOLTAGE");
        q.setVerificationStatus(verification);
        q.setStatus("ACTIVE");
        q.setValidFrom(LocalDate.now().minusYears(1));
        q.setValidUntil(until);
        return q;
    }

    private void mockRows(List<Qualification> rows) {
        QualificationMapper mapper = (QualificationMapper) ReflectionTestUtils.getField(service, "baseMapper");
        when(mapper.selectList(any())).thenReturn(rows);
    }

    @Test
    void verified_in_date_qualification_passes() {
        mockRows(List.of(row("VERIFIED", LocalDate.now().plusDays(10))));
        assertThatCode(() -> service.assertQualified(user, "HIGH_VOLTAGE")).doesNotThrowAnyException();
    }

    @Test
    void expired_or_pending_qualification_is_rejected() {
        mockRows(List.of(row("VERIFIED", LocalDate.now().minusDays(1)), row("PENDING", LocalDate.now().plusDays(1))));
        assertThatThrownBy(() -> service.assertQualified(user, "HIGH_VOLTAGE"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("缺少有效资质");
    }

    @Test
    void demo_qualification_can_be_disabled_for_production() {
        mockRows(List.of(row("DEMO", LocalDate.now().plusYears(1))));
        ReflectionTestUtils.setField(service, "demoQualificationsEnabled", false);
        assertThatThrownBy(() -> service.assertQualified(user, "HIGH_VOLTAGE"))
                .isInstanceOf(BusinessException.class);
    }
}
