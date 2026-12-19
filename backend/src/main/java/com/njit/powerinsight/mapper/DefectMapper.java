package com.njit.powerinsight.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.njit.powerinsight.entity.Defect;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 缺陷 Mapper。
 *
 * <p>看板统计所需的聚合查询全部下推到数据库执行（GROUP BY），
 * 避免此前「全表加载到内存再分组/过滤」带来的性能问题。
 */
@Mapper
public interface DefectMapper extends BaseMapper<Defect> {

    /** 按缺陷类型分组计数。 */
    @Select("SELECT defect_type AS name, COUNT(*) AS cnt FROM pi_defect GROUP BY defect_type")
    List<Map<String, Object>> countGroupByType();

    /** 按缺陷等级分组计数。 */
    @Select("SELECT defect_level AS name, COUNT(*) AS cnt FROM pi_defect GROUP BY defect_level")
    List<Map<String, Object>> countGroupByLevel();

    /** 按处理状态分组计数（供看板待办角标）。 */
    @Select("SELECT status AS name, COUNT(*) AS cnt FROM pi_defect GROUP BY status")
    List<Map<String, Object>> countGroupByStatus();

    /** 按日分组计数（create_time >= start）。 */
    @Select("SELECT DATE_FORMAT(create_time, '%Y-%m-%d') AS day, COUNT(*) AS cnt "
            + "FROM pi_defect WHERE create_time >= #{start} GROUP BY day")
    List<Map<String, Object>> countGroupByDay(@Param("start") LocalDateTime start);
}