package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.common.SequenceNo;
import com.njit.powerinsight.entity.ShiftHandover;
import com.njit.powerinsight.entity.User;
import com.njit.powerinsight.mapper.ShiftHandoverMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** 交接班双签：交班人发起，接班人必须用本人账号签认。 */
@Service
public class ShiftHandoverService extends ServiceImpl<ShiftHandoverMapper, ShiftHandover> {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    public ShiftHandover create(User outgoing, String incomingName, String summary,
                                String pendingItems, String safetyTools) {
        if (!StringUtils.hasText(incomingName) || !StringUtils.hasText(summary)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "接班人与交接内容不能为空");
        }
        if (incomingName.trim().equals(outgoing.getRealName())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "交班人与接班人不能是同一人");
        }
        ShiftHandover h = new ShiftHandover();
        h.setHandoverNo(nextNo());
        h.setOutgoingName(outgoing.getRealName());
        h.setIncomingName(incomingName.trim());
        h.setSummary(summary.trim());
        h.setPendingItems(pendingItems);
        h.setSafetyTools(safetyTools);
        h.setStatus("PENDING_INCOMING");
        h.setCreateTime(LocalDateTime.now().withNano(0));
        this.save(h);
        return h;
    }

    public ShiftHandover accept(Long id, User incoming) {
        ShiftHandover h = this.getById(id);
        if (h == null) throw new BusinessException(ResultCode.NOT_FOUND, "交接班记录不存在");
        if (!"PENDING_INCOMING".equals(h.getStatus())) {
            throw new BusinessException(ResultCode.CONFLICT, "该交接班已签认，不能重复确认");
        }
        if (!incoming.getRealName().equals(h.getIncomingName())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "仅记录的接班人本人可以签认");
        }
        h.setStatus("SIGNED");
        h.setSignedAt(LocalDateTime.now().withNano(0));
        this.updateById(h);
        return h;
    }

    public List<ShiftHandover> listToday(User user) {
        return this.list(new LambdaQueryWrapper<ShiftHandover>()
                .ge(ShiftHandover::getCreateTime, LocalDate.now().atStartOfDay())
                .and(w -> w.eq(ShiftHandover::getOutgoingName, user.getRealName())
                        .or().eq(ShiftHandover::getIncomingName, user.getRealName()))
                .orderByDesc(ShiftHandover::getCreateTime));
    }

    private synchronized String nextNo() {
        String prefix = "SH-" + LocalDate.now().format(NO_FMT) + "-";
        ShiftHandover last = this.getOne(new LambdaQueryWrapper<ShiftHandover>()
                .likeRight(ShiftHandover::getHandoverNo, prefix)
                .orderByDesc(ShiftHandover::getHandoverNo).last("LIMIT 1"), false);
        return SequenceNo.next(prefix, last == null ? null : last.getHandoverNo());
    }
}