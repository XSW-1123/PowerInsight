package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.WorkOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 工单 Mapper。
 */
@Mapper
public interface WorkOrderMapper extends BaseMapper<WorkOrder> {

    /** 按状态分组计数（供看板待办角标）。 */
    @Select("SELECT status AS name, COUNT(*) AS cnt FROM pi_work_order GROUP BY status")
    List<Map<String, Object>> countGroupByStatus();
}