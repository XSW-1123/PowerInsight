package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.entity.ComplianceRequirement;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.mapper.ComplianceRequirementMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 合规需求登记：真实用户证据门槛与公开制度推导分离。 */
@Service
public class ComplianceRequirementService extends ServiceImpl<ComplianceRequirementMapper, ComplianceRequirement> {

    @Transactional(rollbackFor = Exception.class)
    public ComplianceRequirement create(ComplianceRequirement req, User current) {
        if ("REAL_USER".equals(req.getSourceType())) {
            if (!StringUtils.hasText(req.getConfirmedBy()) || !StringUtils.hasText(req.getEvidenceRef())) {
                throw new BusinessException(ResultCode.PARAM_ERROR,
                        "真实用户需求必须填写确认人与书面证据编号，不能用口头假设或演示填写代替");
            }
            req.setVerificationStatus("USER_CONFIRMED");
            req.setConfirmedAt(LocalDateTime.now());
            req.setProposedBy(StringUtils.hasText(req.getProposedBy()) ? req.getProposedBy() : current.getRealName());
        } else if ("PUBLIC_REGULATION".equals(req.getSourceType())
                || "PUBLIC_PROCUREMENT".equals(req.getSourceType())) {
            req.setVerificationStatus("PUBLIC_DERIVED_PENDING_USER_CONFIRMATION");
            req.setConfirmedAt(null);
        } else {
            throw new BusinessException(ResultCode.PARAM_ERROR, "来源类型必须为法规、公开招标或真实用户");
        }
        if (!StringUtils.hasText(req.getStatus())) req.setStatus("OPEN");
        req.setRequirementNo("CR-" + System.currentTimeMillis());
        return save(req) ? req : null;
    }

    public List<ComplianceRequirement> listAll(String sourceType) {
        LambdaQueryWrapper<ComplianceRequirement> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(sourceType)) q.eq(ComplianceRequirement::getSourceType, sourceType);
        q.orderByDesc(ComplianceRequirement::getCreateTime);
        return this.list(q);
    }

    public Map<String, Object> summary() {
        List<ComplianceRequirement> all = list();
        long real = all.stream().filter(x -> "REAL_USER".equals(x.getSourceType())).count();
        long satisfied = all.stream().filter(x -> "SATISFIED".equals(x.getStatus())).count();
        Map<String, Object> m = new HashMap<>();
        m.put("total", all.size());
        m.put("publicDerived", all.size() - real);
        m.put("realUser", real);
        m.put("satisfied", satisfied);
        m.put("realUserPolicy", "只有实际使用方书面提出、登记证据编号并确认的记录才计入真实用户需求；当前为 0 条也如实显示");
        return m;
    }
}