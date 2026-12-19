package com.njit.powerinsight.service;

import com.njit.powerinsight.entity.TelemetryReading;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EnergyHistoryCalculatorTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 10, 1, 0, 0);

    @Test
    void cumulative_meter_delta_is_used_with_full_coverage() {
        List<TelemetryReading> rows = new ArrayList<>();
        rows.add(meter("2026-10-01T00:00", 100));
        rows.add(meter("2026-10-01T01:00", 150));
        rows.add(meter("2026-10-01T02:00", 180));
        Map<String, Object> r = EnergyHistoryCalculator.calculate(rows, START, START.plusHours(2), 60, 15);
        assertThat(r.get("energyKwh")).isEqualTo(80.0);
        assertThat(r.get("method")).isEqualTo("METER_CUMULATIVE");
        assertThat(r.get("coveragePct")).isEqualTo(100.0);
        assertThat(r.get("trustedForSettlement")).isEqualTo(true);
    }

    @Test
    void meter_reset_is_reported_not_counted_as_negative_energy() {
        List<TelemetryReading> rows = new ArrayList<>();
        rows.add(meter("2026-10-01T00:00", 100));
        rows.add(meter("2026-10-01T01:00", 150));
        rows.add(meter("2026-10-01T02:00", 5));
        rows.add(meter("2026-10-01T03:00", 35));
        Map<String, Object> r = EnergyHistoryCalculator.calculate(rows, START, START.plusHours(3), 60, 15);
        assertThat(r.get("energyKwh")).isEqualTo(80.0);
        assertThat(r.get("meterResets")).isEqualTo(true);
        assertThat(r.get("trustedForSettlement")).isEqualTo(false);
    }

    @Test
    void power_gap_is_not_interpolated() {
        List<TelemetryReading> rows = new ArrayList<>();
        rows.add(power("2026-10-01T00:00", 10));
        rows.add(power("2026-10-01T01:00", 10));
        rows.add(power("2026-10-01T05:00", 10));
        Map<String, Object> r = EnergyHistoryCalculator.calculate(rows, START, START.plusHours(5), 60, 60);
        assertThat(r.get("energyKwh")).isEqualTo(10.0);
        assertThat(r.get("method")).isEqualTo("POWER_INTEGRATION");
        assertThat((Double) r.get("coveragePct")).isLessThan(95.0);
        assertThat(r.get("trustedForSettlement")).isEqualTo(false);
    }

    @Test
    void no_real_data_never_returns_simulated_energy() {
        Map<String, Object> r = EnergyHistoryCalculator.calculate(new ArrayList<>(), START, START.plusDays(1), 60, 15);
        assertThat(r.get("method")).isEqualTo("INSUFFICIENT_DATA");
        assertThat(r.get("energyKwh")).isEqualTo(0.0);
        assertThat(r.get("trustedForSettlement")).isEqualTo(false);
    }

    private static TelemetryReading meter(String time, double value) {
        return reading("ENERGY", "kWh", time, value);
    }

    private static TelemetryReading power(String time, double value) {
        return reading("ACTIVE_POWER", "kW", time, value);
    }

    private static TelemetryReading reading(String metric, String unit, String time, double value) {
        TelemetryReading r = new TelemetryReading();
        r.setDeviceId(1L);
        r.setMetric(metric);
        r.setUnit(unit);
        r.setMetricValue(value);
        r.setCollectedAt(LocalDateTime.parse(time));
        r.setSource("FIELD");
        r.setQuality("GOOD");
        return r;
    }
}