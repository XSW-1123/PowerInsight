package com.njit.powerinsight.service;

import com.obs.services.ObsClient;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.io.ByteArrayInputStream;

/**
 * 华为云 OBS 对象存储（巡检照片的可选取证副本）。
 *
 * <p>OBS_ENABLED=true 且配齐 endpoint/bucket/AK/SK 时启用。对象只作为本地
 * 取证备份的冗余副本，不向前端返回公网 URL；前端统一走带有效期的签名访问。
 * 桶必须保持私有，禁止匿名读。
 */
@Slf4j
@Service
public class ObsStorage {

    @Value("${obs.enabled:false}")
    private boolean enabled;

    @Value("${obs.endpoint:}")
    private String endpoint;

    @Value("${obs.bucket:}")
    private String bucket;

    @Value("${obs.ak:}")
    private String ak;

    @Value("${obs.sk:}")
    private String sk;

    private ObsClient client;

    @PostConstruct
    public void init() {
        if (enabled && !endpoint.isBlank() && !bucket.isBlank() && !ak.isBlank() && !sk.isBlank()) {
            client = new ObsClient(ak, sk, endpoint);
            log.info("华为云 OBS 上传通道已启用：bucket={}", bucket);
        } else {
            enabled = false;
            log.info("OBS 未启用，巡检照片使用本地存储");
        }
    }

    public boolean enabled() {
        return enabled && client != null;
    }

    /**
     * 上传私有对象；成功返回 true，失败返回 false。绝不构造公开对象 URL。
     */
    public boolean put(String key, byte[] data) {
        if (!enabled()) {
            return false;
        }
        try (ByteArrayInputStream in = new ByteArrayInputStream(data)) {
            com.obs.services.model.PutObjectResult result = client.putObject(bucket, key, in);
            if (result == null || result.getStatusCode() != 200) {
                log.warn("OBS 上传失败：status={}", result == null ? "null" : result.getStatusCode());
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("OBS 上传异常：{}", e.getMessage());
            return false;
        }
    }
}
