package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.AuditLog;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

@Mapper
public interface AuditLogMapper extends BaseMapper<AuditLog> {

    /** 仅允许系统按保留策略清理，业务接口不得调用。 */
    @Delete("DELETE FROM pi_audit_log WHERE created_at < #{cutoff}")
    int purgeBefore(@Param("cutoff") LocalDateTime cutoff);
}