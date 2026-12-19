package com.njit.powerinsight.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link PageParams} 单元测试：分页参数越界收口。
 */
class PageParamsTest {

    @Test
    void page_num_should_not_below_1() {
        assertThat(PageParams.pageNum(0)).isEqualTo(1);
        assertThat(PageParams.pageNum(-5)).isEqualTo(1);
        assertThat(PageParams.pageNum(3)).isEqualTo(3);
    }

    @Test
    void page_size_should_be_clamped_to_1_and_max() {
        assertThat(PageParams.pageSize(0)).isEqualTo(1);
        assertThat(PageParams.pageSize(-1)).isEqualTo(1);
        assertThat(PageParams.pageSize(10)).isEqualTo(10);
        assertThat(PageParams.pageSize(PageParams.MAX_PAGE_SIZE + 1)).isEqualTo(PageParams.MAX_PAGE_SIZE);
        assertThat(PageParams.pageSize(100000)).isEqualTo(PageParams.MAX_PAGE_SIZE);
    }
}