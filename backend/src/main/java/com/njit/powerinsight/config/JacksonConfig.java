package com.njit.powerinsight.config;

import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateTimeDeserializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateTimeSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Jackson 时间序列化配置。
 *
 * <p>{@code spring.jackson.date-format} 仅对 {@link java.util.Date} 生效，
 * 对 {@link LocalDateTime} 无效（此前接口返回 ISO 格式 {@code 2026-10-25T15:17:38}）。
 * 这里统一 LocalDateTime 的序列化格式，保证前后端时间格式一致。
 */
@Configuration
public class JacksonConfig {

    private static final String DATE_TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer localDateTimeCustomizer() {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern(DATE_TIME_PATTERN);
        return builder -> builder
                .serializerByType(LocalDateTime.class, new LocalDateTimeSerializer(fmt))
                .deserializerByType(LocalDateTime.class, new LocalDateTimeDeserializer(fmt));
    }
}