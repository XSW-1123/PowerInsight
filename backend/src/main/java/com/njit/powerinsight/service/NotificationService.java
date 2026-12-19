package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.entity.Notification;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.mapper.NotificationMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/** 站内通知：业务事务内写通知失败只记日志，不能反向阻断缺陷/工单主流程。 */
@Service
public class NotificationService extends ServiceImpl<NotificationMapper, Notification> {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    public void notifySafe(String category, String severity, String title, String content,
                           String targetRole, String targetUser, String bizType, Long bizId) {
        try {
            Notification n = new Notification();
            n.setCategory(category);
            n.setSeverity(severity);
            n.setTitle(title);
            n.setContent(content);
            n.setTargetRole(targetRole);
            n.setTargetUser(targetUser);
            n.setBizType(bizType);
            n.setBizId(bizId);
            n.setReadFlag(false);
            n.setCreatedAt(LocalDateTime.now().withNano(0));
            this.save(n);
        } catch (Exception ex) {
            log.warn("站内通知写入失败（不阻断业务）：{}", ex.getMessage());
        }
    }

    public List<Notification> my(User user, boolean unreadOnly) {
        LambdaQueryWrapper<Notification> q = new LambdaQueryWrapper<Notification>()
                .eq(Notification::getTargetRole, user.getRole())
                .and(w -> w.isNull(Notification::getTargetUser).or().eq(Notification::getTargetUser, "").or()
                        .eq(Notification::getTargetUser, user.getRealName()))
                .orderByDesc(Notification::getCreatedAt)
                .last("LIMIT 50");
        if (unreadOnly) q.eq(Notification::getReadFlag, false);
        return this.list(q);
    }

    public long unread(User user) {
        return this.count(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getTargetRole, user.getRole())
                .and(w -> w.isNull(Notification::getTargetUser).or().eq(Notification::getTargetUser, "").or()
                        .eq(Notification::getTargetUser, user.getRealName()))
                .eq(Notification::getReadFlag, false));
    }

    public void markRead(Long id, User user) {
        Notification n = this.getById(id);
        if (n == null) throw new BusinessException(ResultCode.NOT_FOUND, "通知不存在");
        if (!user.getRole().equals(n.getTargetRole())
                || (n.getTargetUser() != null && !n.getTargetUser().isEmpty()
                && !n.getTargetUser().equals(user.getRealName()))) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权读取该通知");
        }
        n.setReadFlag(true);
        this.updateById(n);
    }
}