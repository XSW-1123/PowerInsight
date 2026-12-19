package com.njit.powerinsight.config;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * 缓存小型 JSON 请求体，供审计拦截器在请求完成后读取。
 * 文件上传不缓存正文，避免把图片/CSV 复制进内存和审计日志。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class ContentCachingFilter extends OncePerRequestFilter {

    private static final int CACHE_LIMIT = 16 * 1024;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String contentType = request.getContentType();
        boolean multipart = contentType != null && contentType.toLowerCase().startsWith("multipart/");
        if (multipart || !request.getRequestURI().startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }
        ContentCachingRequestWrapper wrapper = new ContentCachingRequestWrapper(request, CACHE_LIMIT);
        filterChain.doFilter(wrapper, response);
    }
}