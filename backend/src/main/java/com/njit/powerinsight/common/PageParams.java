package com.njit.powerinsight.common;

/**
 * 分页参数规范：统一收口页码、每页条数的合法区间，
 * 避免 {@code pageSize=0/-1/100000} 之类的越界值直接打到数据库。
 */
public final class PageParams {

    /** 单页最大条数 */
    public static final long MAX_PAGE_SIZE = 100L;

    private PageParams() {
    }

    public static long pageNum(long pageNum) {
        return Math.max(pageNum, 1);
    }

    public static long pageSize(long pageSize) {
        return Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
    }
}