package com.njit.powerinsight.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link FivePreventionChecker} 单元测试：五条规则逐条覆盖正例与反例。
 */
class FivePreventionCheckerTest {

    private static List<String> goodSteps() {
        return List.of(
                "核对1号高压开关柜设备名称与编号无误",
                "断开1号高压开关柜断路器并确认分闸指示",
                "在断路器两侧验明确无电压",
                "合上接地刀闸并确认机械闭锁到位",
                "装设遮栏并悬挂止步高压危险标示牌，设专人监护",
                "检修完成后拉开接地刀闸",
                "检查设备无遗留物后合上断路器恢复送电");
    }

    private static FivePreventionChecker.CheckItem find(List<FivePreventionChecker.CheckItem> items,
                                                        String namePrefix) {
        return items.stream().filter(i -> i.getName().startsWith(namePrefix)).findFirst().orElseThrow();
    }

    @Test
    void good_sequence_should_pass_all_five_rules() {
        List<FivePreventionChecker.CheckItem> items = FivePreventionChecker.check(goodSteps());
        assertThat(items).hasSize(5);
        assertThat(FivePreventionChecker.allPassed(items)).isTrue();
    }

    @Test
    void missing_verify_step_should_fail_rule1() {
        List<String> steps = goodSteps();
        steps = steps.stream().filter(s -> !s.contains("核对")).toList();
        assertThat(find(FivePreventionChecker.check(steps), "防止误分").isPass()).isFalse();
    }

    @Test
    void isolator_before_breaker_should_fail_rule2() {
        List<String> steps = List.of(
                "核对设备名称与编号",
                "拉开母线侧隔离开关",
                "断开断路器",
                "验电后挂接地线",
                "装设遮栏并设专人监护",
                "拆除接地线后合上断路器送电");
        assertThat(find(FivePreventionChecker.check(steps), "防止带负荷").isPass()).isFalse();
    }

    @Test
    void grounding_without_voltage_check_should_fail_rule3() {
        List<String> steps = List.of(
                "核对设备名称与编号",
                "断开断路器",
                "合上接地刀闸",
                "装设遮栏并悬挂标示牌",
                "拉开接地刀闸",
                "合上断路器恢复送电");
        assertThat(find(FivePreventionChecker.check(steps), "防止带电挂").isPass()).isFalse();
    }

    @Test
    void energize_with_ground_should_fail_rule4() {
        List<String> steps = List.of(
                "核对设备名称与编号",
                "断开断路器",
                "验电后合上接地刀闸",
                "装设遮栏并设专人监护",
                "合上断路器恢复送电");
        assertThat(find(FivePreventionChecker.check(steps), "防止带接地").isPass()).isFalse();
    }

    @Test
    void missing_fence_should_fail_rule5() {
        List<String> steps = goodSteps().stream()
                .filter(s -> !s.contains("遮栏")).toList();
        assertThat(find(FivePreventionChecker.check(steps), "防止误入").isPass()).isFalse();
    }

    @Test
    void reopened_breaker_must_not_reuse_old_open_state() {
        List<String> steps = List.of(
                "核对设备名称与编号", "断开断路器", "合上断路器", "拉开母线侧隔离开关",
                "验电后挂接地线", "装设遮栏", "拆除接地线后送电");
        assertThat(find(FivePreventionChecker.check(steps), "防止带负荷").isPass()).isFalse();
    }

    @Test
    void rehearsal_should_expose_step_states_and_risk_location() {
        java.util.Map<String, Object> good = FivePreventionChecker.rehearse(goodSteps());
        assertThat(good.get("passed")).isEqualTo(true);
        assertThat((java.util.List<?>) good.get("steps")).hasSize(goodSteps().size());

        java.util.Map<String, Object> bad = FivePreventionChecker.rehearse(List.of(
                "核对设备名称与编号", "断开断路器", "验电后合上接地刀闸", "装设遮栏", "合上断路器送电"));
        assertThat(bad.get("passed")).isEqualTo(false);
        assertThat(bad.get("riskCount")).isEqualTo(1);
    }

    @Test
    void empty_steps_should_fail_all_rules() {
        List<FivePreventionChecker.CheckItem> items = FivePreventionChecker.check(List.of());
        assertThat(FivePreventionChecker.allPassed(items)).isFalse();
    }

    @Test
    void incomplete_check_list_should_never_pass_issuance() {
        // 解析失败的存档（少于 5 条）不得被视为通过——防止「空校验」签出票面
        assertThat(FivePreventionChecker.allPassed(List.of())).isFalse();
        assertThat(FivePreventionChecker.allPassed(List.of(
                new FivePreventionChecker.CheckItem("防止误分、误合断路器", true, "")))).isFalse();
        assertThat(FivePreventionChecker.allPassed(null)).isFalse();
    }
}
