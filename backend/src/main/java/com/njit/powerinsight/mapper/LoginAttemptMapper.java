package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.LoginAttempt;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

@Mapper
public interface LoginAttemptMapper extends BaseMapper<LoginAttempt> {

    @Insert("INSERT IGNORE INTO pi_login_attempt(scope_key, window_start, attempt_count, blocked_until, updated_at) "
            + "VALUES(#{key}, #{now}, 0, NULL, #{now})")
    int ensureRow(@Param("key") String key, @Param("now") LocalDateTime now);

    @Select("SELECT id, scope_key, window_start, attempt_count, blocked_until, updated_at "
            + "FROM pi_login_attempt WHERE scope_key = #{key} FOR UPDATE")
    LoginAttempt lockRow(@Param("key") String key);
}