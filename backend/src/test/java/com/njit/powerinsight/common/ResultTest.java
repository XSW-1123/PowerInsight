package com.njit.powerinsight.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link Result} 单元测试。
 */
class ResultTest {

    @Test
    void success_should_wrap_data_with_code_zero() {
        Result<String> result = Result.success("data");
        assertThat(result.getCode()).isZero();
        assertThat(result.getData()).isEqualTo("data");
        assertThat(result.getMessage()).isEqualTo("success");
    }

    @Test
    void success_without_data_should_have_null_data() {
        Result<Void> result = Result.success();
        assertThat(result.getCode()).isZero();
        assertThat(result.getData()).isNull();
    }

    @Test
    void fail_should_carry_code_and_message() {
        Result<Void> result = Result.fail(ResultCode.PARAM_ERROR);
        assertThat(result.getCode()).isEqualTo(400);
        assertThat(result.getMessage()).isEqualTo("参数错误");
    }
}