package com.njit.powerinsight.common;

/**
 * 业务编号生成工具。
 *
 * <p>此前各服务用 {@code count() + 1} 生成编号，存在两个问题：
 * 1）并发下会生成重复编号；2）记录被删除后编号会重复或跳号。
 * 这里改为「取当日已有最大编号 + 1」，配合唯一索引可保证唯一且连续。
 */
public final class SequenceNo {

    private SequenceNo() {
    }

    /**
     * 生成下一个编号。
     *
     * @param prefix 形如 {@code DF-20261025-} 的编号前缀
     * @param lastNo 当日已有的最大编号（可为 null）
     * @return 前缀 + 3 位流水，例如 {@code DF-20261025-002}
     */
    public static String next(String prefix, String lastNo) {
        int seq = 1;
        if (lastNo != null && lastNo.length() > prefix.length()) {
            try {
                seq = Integer.parseInt(lastNo.substring(prefix.length())) + 1;
            } catch (NumberFormatException ignored) {
                // 历史数据格式异常时回退为 1
            }
        }
        return prefix + String.format("%03d", seq);
    }
}