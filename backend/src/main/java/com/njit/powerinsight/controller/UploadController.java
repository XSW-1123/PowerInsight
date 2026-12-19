package com.njit.powerinsight.controller;

import com.njit.powerinsight.common.BusinessException;
import com.njit.powerinsight.common.Result;
import com.njit.powerinsight.common.ResultCode;
import com.njit.powerinsight.service.ObsStorage;
import com.njit.powerinsight.service.PhotoAccessService;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 巡检/缺陷照片上传与签名读取。
 *
 * <p>文件名由服务端生成 UUID，按真实图片魔数校验；照片不再公开静态访问，
 * 必须持带有效期的 HMAC 签名 URL。OBS 仅作为取证副本，不向前端暴露公网对象 URL。
 */
@RestController
@RequestMapping("/upload")
public class UploadController {

    private static final long MAX_SIZE = 10L * 1024 * 1024;
    private static final Set<String> ALLOWED_EXT = Set.of("jpg", "jpeg", "png", "webp", "bmp");

    private final String uploadDir;
    private final ObsStorage obsStorage;
    private final PhotoAccessService photoAccessService;

    public UploadController(@org.springframework.beans.factory.annotation.Value("${app.upload-dir:./uploads}") String uploadDir,
                            ObsStorage obsStorage,
                            PhotoAccessService photoAccessService) {
        this.uploadDir = Paths.get(uploadDir).toAbsolutePath().normalize().toString();
        this.obsStorage = obsStorage;
        this.photoAccessService = photoAccessService;
    }

    @PostMapping
    public Result<Map<String, Object>> upload(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件不能为空");
        }
        if (file.getSize() > MAX_SIZE) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件大小不能超过 10MB");
        }
        String original = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        int dot = original.lastIndexOf('.');
        String ext = dot >= 0 ? original.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        if (!ALLOWED_EXT.contains(ext)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "仅支持图片格式：" + ALLOWED_EXT);
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "无法读取上传文件");
        }
        if (!isImageContent(bytes, ext)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件内容与图片格式不符，已拒绝上传");
        }
        String month = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM"));
        String stored = month + "/" + UUID.randomUUID().toString().replace("-", "") + "." + ext;
        Path target = Paths.get(uploadDir, stored);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
        } catch (IOException e) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "文件保存失败：" + e.getMessage());
        }
        // OBS 仅作冗余取证副本，返回值不暴露；前端统一走限时签名 URL。
        obsStorage.put(stored, bytes);
        return Result.success(Map.of(
                "url", photoAccessService.signedUrl(stored),
                "path", stored,
                "name", original,
                "size", file.getSize(),
                "expiresInMinutes", 30));
    }

    /** 为已上传照片重新签发短时 URL（需登录）。 */
    @GetMapping("/sign")
    public Result<Map<String, Object>> sign(@RequestParam("path") String path) {
        String url = photoAccessService.signedUrl(path);
        return Result.success(Map.of("url", url, "expiresInMinutes", 30));
    }

    /** 签名读取：<img> 可直接使用，无需携带 Authorization 头。 */
    @GetMapping("/files/**")
    public ResponseEntity<Resource> file(@RequestParam("expires") String expires,
                                         @RequestParam("signature") String signature,
                                         javax.servlet.http.HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        String path = uri.startsWith(context) ? uri.substring(context.length()) : uri;
        String prefix = "/upload/files/";
        if (!path.startsWith(prefix)) {
            return ResponseEntity.status(403).build();
        }
        String relative = path.substring(prefix.length());
        try {
            Resource resource = photoAccessService.open(relative, expires, signature);
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(PhotoAccessService.contentType(relative)))
                    .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePrivate())
                    .header("X-Content-Type-Options", "nosniff")
                    .body(resource);
        } catch (BusinessException ex) {
            return ResponseEntity.status(ResultCode.httpStatusOf(ex.getCode())).build();
        }
    }

    private static boolean isImageContent(byte[] b, String ext) {
        if (b == null || b.length < 12) return false;
        if (("jpg".equals(ext) || "jpeg".equals(ext))) {
            return (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
        }
        if ("png".equals(ext)) {
            return (b[0] & 0xFF) == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47;
        }
        if ("bmp".equals(ext)) return b[0] == 0x42 && b[1] == 0x4D;
        if ("webp".equals(ext)) {
            return b[0] == 0x52 && b[1] == 0x49 && b[2] == 0x46 && b[3] == 0x46
                    && b[8] == 0x57 && b[9] == 0x45 && b[10] == 0x42 && b[11] == 0x50;
        }
        return false;
    }
}