package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.Device;
import org.apache.ibatis.annotations.Mapper;

/**
 * 设备台账 Mapper。
 */
@Mapper
public interface DeviceMapper extends BaseMapper<Device> {
}