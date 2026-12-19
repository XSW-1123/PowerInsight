package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.LoginCaptcha;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface LoginCaptchaMapper extends BaseMapper<LoginCaptcha> {
}