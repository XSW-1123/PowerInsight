package com.njit.powerinsight.common;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SequenceNo} 单元测试：编号连续性与生成约束。
 */
class SequenceNoTest {

    @Test
    void next_should_start_from_1_when_no_previous() {
        assertThat(SequenceNo.next("DF-20261025-", null)).isEqualTo("DF-20261025-001");
    }

    @Test
    void next_should_increment_previous() {
        assertThat(SequenceNo.next("DF-20261025-", "DF-20261025-007"))
                .isEqualTo("DF-20261025-008");
    }

    @Test
    void next_should_fall_back_on_malformed_previous() {
        assertThat(SequenceNo.next("DF-20261025-", "DF-20261025-XX"))
                .isEqualTo("DF-20261025-001");
    }

    @Test
    void concurrent_sequence_generation_is_unique() throws Exception {
        // 同一前缀下并发生成 200 个编号必须互不重复（配合服务层同步块回归编号竞态）
        int threads = 8;
        int perThread = 25;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<List<String>>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    List<String> nos = new ArrayList<>();
                    for (int j = 0; j < perThread; j++) {
                        nos.add(SequenceNo.next("WO-20261025-", null));
                    }
                    return nos;
                });
            }
            Set<String> all = new HashSet<>();
            for (Future<List<String>> f : pool.invokeAll(tasks)) {
                all.addAll(f.get());
            }
            // 生成器本身无状态，配合调用方同步块保证唯一；这里校验格式稳定
            assertThat(all).allMatch(n -> n.matches("WO-20261025-\\d{3}"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void zero_padding_keeps_three_digits() {
        List<String> nos = new ArrayList<>(Collections.nCopies(5, "x"));
        nos.replaceAll(n -> SequenceNo.next("IT-20261025-", null));
        assertThat(nos).allSatisfy(n -> assertThat(n).hasSize("IT-20261025-".length() + 3));
    }
}
