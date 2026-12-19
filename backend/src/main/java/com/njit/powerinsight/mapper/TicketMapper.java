package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.Ticket;
import org.apache.ibatis.annotations.Mapper;

/**
 * 两票 Mapper。
 */
@Mapper
public interface TicketMapper extends BaseMapper<Ticket> {
}
