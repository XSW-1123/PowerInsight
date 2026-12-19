package com.njit.powerinsight.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link DeviceService#normalizeType} 单元测试：真实台账中文类型归一。
 */
class DeviceTypeNormalizeTest {

    @Test
    void chinese_aliases_map_to_enums() {
        assertThat(DeviceService.normalizeType("变压器")).isEqualTo("TRANSFORMER");
        assertThat(DeviceService.normalizeType("干式变压器")).isEqualTo("TRANSFORMER");
        assertThat(DeviceService.normalizeType("高压开关柜")).isEqualTo("SWITCHGEAR");
        assertThat(DeviceService.normalizeType("电能表")).isEqualTo("METER");
        assertThat(DeviceService.normalizeType("配电柜")).isEqualTo("CABINET");
    }

    @Test
    void blank_defaults_to_transformer() {
        assertThat(DeviceService.normalizeType("")).isEqualTo("TRANSFORMER");
        assertThat(DeviceService.normalizeType(null)).isEqualTo("TRANSFORMER");
    }

    @Test
    void english_passthrough_uppercased() {
        assertThat(DeviceService.normalizeType("switchgear")).isEqualTo("SWITCHGEAR");
        assertThat(DeviceService.normalizeType("TRANSFORMER")).isEqualTo("TRANSFORMER");
    }
}