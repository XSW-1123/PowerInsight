package com.njit.powerinsight.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link DeviceService} 单元测试。
 *
 * <p>覆盖下次巡检日期推导这一被看板与 AI 诊断 Agent 共同依赖的纯业务规则。
 */
class DeviceServiceTest {

    private final DeviceService deviceService = new DeviceService(null, null, null);

    @Test
    void next_inspect_date_should_follow_inspect_cycle() {
        assertThat(DeviceService.nextInspectDate(15)).isEqualTo(LocalDate.now().plusDays(15));
        assertThat(DeviceService.nextInspectDate(60)).isEqualTo(LocalDate.now().plusDays(60));
        // 未设置周期时默认 30 天
        assertThat(DeviceService.nextInspectDate(null)).isEqualTo(LocalDate.now().plusDays(30));
    }
}