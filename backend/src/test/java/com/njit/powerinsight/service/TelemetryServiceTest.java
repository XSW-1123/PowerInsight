package com.njit.powerinsight.service;

import com.njit.powerinsight.entity.TelemetryReading;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class TelemetryServiceTest {

    @Test
    void valid_field_reading_passes_quality_checks() {
        TelemetryReading r = reading("HUMIDITY", 65.0, "%RH");
        assertThat(TelemetryService.validateReading(r)).isNull();
    }

    @Test
    void invalid_unit_range_and_future_are_quarantined() {
        assertThat(TelemetryService.validateReading(reading("HUMIDITY", 130.0, "%RH"))).contains("物理量程");
        assertThat(TelemetryService.validateReading(reading("HUMIDITY", 65.0, "kW"))).contains("单位不匹配");
        TelemetryReading future = reading("HUMIDITY", 65.0, "%RH");
        future.setCollectedAt(LocalDateTime.now().plusHours(1));
        assertThat(TelemetryService.validateReading(future)).contains("超过当前时间");
    }

    @Test
    void csv_parser_preserves_quoted_comma() {
        assertThat(TelemetryService.parseCsvLine("1,PD-01,ACTIVE_POWER,23.5,kW,2026-10-31T10:00:00,\"gw,01\""))
                .hasSize(7).last().isEqualTo("gw,01");
    }

    private static TelemetryReading reading(String metric, double value, String unit) {
        TelemetryReading r = new TelemetryReading();
        r.setRoomCode("PD-01");
        r.setMetric(metric);
        r.setMetricValue(value);
        r.setUnit(unit);
        r.setCollectedAt(LocalDateTime.now());
        return r;
    }
}
