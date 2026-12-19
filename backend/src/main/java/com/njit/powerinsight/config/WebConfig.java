package com.njit.powerinsight.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 配置：跨域 + 统一 Token 鉴权 + 巡检照片静态资源 + RestTemplate。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final TokenAuthInterceptor tokenAuthInterceptor;
    private final AuditLogInterceptor auditLogInterceptor;

    @Value("${app.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
    private String allowedOrigins;

    public WebConfig(TokenAuthInterceptor tokenAuthInterceptor, AuditLogInterceptor auditLogInterceptor) {
        this.tokenAuthInterceptor = tokenAuthInterceptor;
        this.auditLogInterceptor = auditLogInterceptor;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // 前端通过 axios 调用，不依赖 Cookie；关闭凭证可避免「任意源 + 凭证」的安全风险
        registry.addMapping("/**")
                .allowedOrigins(org.springframework.util.StringUtils.commaDelimitedListToStringArray(allowedOrigins))
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(false)
                .maxAge(3600);
    }

    /**
     * 统一鉴权：除登录/健康检查/签名照片访问外，全部要求令牌或服务令牌。
     * 审计拦截器先注册，确保被拒绝的请求也留下安全日志。
     * 上传图片不再作为匿名静态目录开放，改由带有效期的签名 URL 读取。
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(auditLogInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns("/demo/**", "/swagger-ui/**", "/swagger-ui.html",
                        "/v3/api-docs/**", "/error");
        registry.addInterceptor(tokenAuthInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns(
                        "/auth/login",
                        "/auth/register",
                        "/auth/captcha",
                        "/dashboard/health",
                        "/upload/files/**",
                        "/demo/**",
                        "/swagger-ui/**",
                        "/swagger-ui.html",
                        "/v3/api-docs/**",
                        "/error");
    }

    /** 仅保留公开演示图集；私人巡检照片必须走 /upload/files/** 签名校验。 */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/demo/**").addResourceLocations("classpath:/demo/");
    }

    @Bean
    public RestTemplate restTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(60000);
        return new RestTemplate(factory);
    }
}
