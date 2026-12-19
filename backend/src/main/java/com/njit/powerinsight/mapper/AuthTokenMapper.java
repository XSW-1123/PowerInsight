package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.AuthToken;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AuthTokenMapper extends BaseMapper<AuthToken> {

    /** 改密或撤销 MFA 后，使该用户全部旧令牌失效。 */
    @Update("UPDATE pi_auth_token SET revoked = 1 WHERE user_id = #{userId} AND revoked = 0")
    int revokeAllForUser(@Param("userId") Long userId);
}
