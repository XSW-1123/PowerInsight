package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.ResultCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;

/**
 * 私有巡检照片的限时签名访问。
 *
 * <p>照片不再通过匿名静态目录暴露；URL 含过期时间和 HMAC-SHA256 签名，
 * 过期后自动失效。签名只覆盖规范化相对路径与过期时间，不能跨对象复用。
 * 生产环境必须通过 PHOTO_SIGNING_SECRET 固定密钥，否则重启后旧链接失效。
 */
@Service
public class PhotoAccessService {

    private static final Set<String> ALLOWED_EXT = Set.of("jpg", "jpeg", "png", "webp", "bmp");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path root;
    private final int ttlMinutes;
    private final byte[] secret;

    public PhotoAccessService(@Value("${app.upload-dir:./uploads}") String uploadDir,
                              @Value("${security.photo-signing-secret:}") String configuredSecret,
                              @Value("${app.photo-url-ttl-minutes:30}") int ttlMinutes) {
        this.root = Paths.get(uploadDir).toAbsolutePath().normalize();
        this.ttlMinutes = Math.max(1, Math.min(ttlMinutes, 1440));
        if (configuredSecret != null && configuredSecret.length() >= 32) {
            this.secret = configuredSecret.getBytes(StandardCharsets.UTF_8);
        } else {
            byte[] random = new byte[32];
            RANDOM.nextBytes(random);
            this.secret = Base64.getEncoder().encode(random);
        }
    }

    @PostConstruct
    public void warnIfEphemeralSecret() {
        if (secret.length > 0 && System.getenv("PHOTO_SIGNING_SECRET") == null) {
            org.slf4j.LoggerFactory.getLogger(PhotoAccessService.class).warn(
                    "PHOTO_SIGNING_SECRET 未配置，已生成进程级随机密钥；重启后旧照片链接会失效。生产必须显式配置。");
        }
    }

    public String signedUrl(String relativePath) {
        String normalized = normalize(relativePath);
        long expires = Instant.now().plusSeconds(ttlMinutes * 60L).getEpochSecond();
        String signature = sign(normalized, expires);
        return "/api/upload/files/" + normalized + "?expires=" + expires + "&signature=" + signature;
    }

    /** 校验签名、过期时间与目录边界；任何失败都不返回具体内部路径。 */
    public Resource open(String relativePath, String expires, String signature) {
        String normalized;
        try {
            normalized = normalize(relativePath);
        } catch (BusinessException ex) {
            throw new BusinessException(ResultCode.FORBIDDEN, "照片地址无效");
        }
        long expiresAt;
        try {
            expiresAt = Long.parseLong(expires);
        } catch (Exception ex) {
            throw new BusinessException(ResultCode.FORBIDDEN, "照片链接缺少有效期限");
        }
        long now = Instant.now().getEpochSecond();
        if (expiresAt < now) {
            throw new BusinessException(ResultCode.FORBIDDEN, "照片链接已过期，请重新获取");
        }
        if (expiresAt > now + ttlMinutes * 60L + 300) {
            throw new BusinessException(ResultCode.FORBIDDEN, "照片链接有效期超出允许范围");
        }
        if (signature == null || !MessageDigest.isEqual(
                sign(normalized, expiresAt).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(ResultCode.FORBIDDEN, "照片链接签名无效");
        }
        Path target = root.resolve(normalized).normalize();
        if (!target.startsWith(root) || !Files.isRegularFile(target)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "照片不存在");
        }
        return new FileSystemResource(target);
    }

    public static String contentType(String relativePath) {
        String lower = relativePath.toLowerCase();
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".bmp")) return "image/bmp";
        return "image/jpeg";
    }

    private String sign(String normalized, long expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] digest = mac.doFinal((normalized + "\n" + expires).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("照片签名失败", ex);
        }
    }

    private static String normalize(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "照片路径不能为空");
        }
        String path = relativePath.replace('\\', '/').trim();
        while (path.startsWith("/")) path = path.substring(1);
        if (path.contains("..") || path.contains(":") || path.length() > 200
                || !path.matches("[0-9]{6}/[a-f0-9]{32}\\.[a-z]{3,4}")) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "照片路径格式非法");
        }
        String ext = path.substring(path.lastIndexOf('.') + 1);
        if (!ALLOWED_EXT.contains(ext)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "不支持的图片格式");
        }
        return path;
    }
}