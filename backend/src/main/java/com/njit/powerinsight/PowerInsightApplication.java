package com.njit.powerinsight;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 「智巡电务」校园配电房智能运维管理系统 —— 业务后端启动类。
 *
 * <p>说明：本服务承载设备台账、巡检任务、缺陷、工单、看板统计等业务能力，
 * 并以 REST API 形式对外提供，同时作为 Python AI 微服务的「工具（Tool）」后端。
 */
@SpringBootApplication
@EnableScheduling
@MapperScan("com.njit.powerinsight.mapper")
public class PowerInsightApplication {

    public static void main(String[] args) {
        SpringApplication.run(PowerInsightApplication.class, args);
    }
}