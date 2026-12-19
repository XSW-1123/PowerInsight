package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.entity.Qualification;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.mapper.QualificationMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 真实资质准入：岗位类型、有效期、官方/单位核验、撤销和演示隔离。 */
@Service
public class QualificationService extends ServiceImpl<QualificationMapper, Qualification> {

    public static final Set<String> TYPES = new HashSet<>(Arrays.asList(
            "HIGH_VOLTAGE", "TICKET_ISSUER", "TICKET_PERMITTER", "OPERATOR", "GUARDIAN", "WORK_LEADER"));

    @Value("${security.demo-qualifications-enabled:true}")
    private boolean demoQualificationsEnabled;

    public void assertQualified(User user, String type) {
        if (user == null || user.getId() == null || user.getId() <= 0 || "AGENT".equals(user.getRole())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "AI 或匿名身份不能办理需要人员资质的操作");
        }
        List<Qualification> rows = this.list(new LambdaQueryWrapper<Qualification>()
                .eq(Qualification::getUserId, user.getId())
                .eq(Qualification::getQualificationType, type)
                .eq(Qualification::getStatus, "ACTIVE"));
        LocalDate today = LocalDate.now();
        boolean qualified = rows.stream().anyMatch(q -> valid(q, today)
                && ("VERIFIED".equals(q.getVerificationStatus())
                || ("DEMO".equals(q.getVerificationStatus()) && demoQualificationsEnabled)));
        if (!qualified) {
            throw new BusinessException(ResultCode.FORBIDDEN,
                    "缺少有效资质：" + type + "，请完成证书与有效期核验，演示资质不得用于生产");
        }
    }

    private boolean valid(Qualification q, LocalDate today) {
        return q.getValidUntil() != null && !today.isAfter(q.getValidUntil())
                && (q.getValidFrom() == null || !today.isBefore(q.getValidFrom()));
    }

    public Qualification create(Qualification q) {
        validate(q);
        q.setId(null);
        q.setVerificationStatus("PENDING");
        q.setStatus("ACTIVE");
        this.save(q);
        return q;
    }

    public void verify(Long id) {
        Qualification q = require(id);
        validate(q);
        if ("REVOKED".equals(q.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "已撤销资质不能重新核验，请重新登记");
        }
        q.setVerificationStatus("VERIFIED");
        q.setVerifiedAt(LocalDateTime.now());
        this.updateById(q);
    }

    public void revoke(Long id) {
        Qualification q = require(id);
        q.setStatus("REVOKED");
        this.updateById(q);
    }

    public List<Qualification> expiring(int days) {
        LocalDate end = LocalDate.now().plusDays(Math.max(1, Math.min(days, 365)));
        return this.list(new LambdaQueryWrapper<Qualification>()
                .eq(Qualification::getStatus, "ACTIVE")
                .le(Qualification::getValidUntil, end)
                .orderByAsc(Qualification::getValidUntil));
    }

    private Qualification require(Long id) {
        Qualification q = this.getById(id);
        if (q == null) throw new BusinessException(ResultCode.NOT_FOUND, "资质记录不存在：" + id);
        return q;
    }

    private void validate(Qualification q) {
        if (q == null || q.getUserId() == null || !TYPES.contains(q.getQualificationType())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "人员或资质类型不合法");
        }
        if (!StringUtils.hasText(q.getCertificateNo()) || !StringUtils.hasText(q.getIssuingAuthority())
                || q.getValidUntil() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "证书编号、批准/发证机构与有效期不能为空");
        }
        if (q.getValidFrom() != null && q.getValidUntil().isBefore(q.getValidFrom())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "资质有效期起止不合法");
        }
    }
}
