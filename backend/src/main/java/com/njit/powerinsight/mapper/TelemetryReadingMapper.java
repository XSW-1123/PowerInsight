package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.TelemetryReading;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TelemetryReadingMapper extends BaseMapper<TelemetryReading> {
}
