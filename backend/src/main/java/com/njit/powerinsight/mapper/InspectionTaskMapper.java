package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.InspectionTask;
import org.apache.ibatis.annotations.Mapper;

/**
 * 巡检任务 Mapper。
 */
@Mapper
public interface InspectionTaskMapper extends BaseMapper<InspectionTask> {
}