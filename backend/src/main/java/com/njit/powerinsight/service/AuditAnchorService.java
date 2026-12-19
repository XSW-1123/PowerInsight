package com.njit.powerinsight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.njit.powerinsight.entity.AuditLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 审计链外锚：每天把链尾哈希写入独立目录，并可选推送到外部 SIEM/Webhook。
 *
 * <p>哈希链只能发现“改写”，无法阻止有数据库权限的人重算整条链；把每日
 * 末哈希外送到独立卷/WORM/SIEM 后，才能证明某个时间点之后的链未被重造。
 * 本服务不删除历史锚点文件。
 */
@Service
public class AuditAnchorService {

    private static final Logger log = LoggerFactory.getLogger(AuditAnchorService.class);

    private final AuditLogService auditLogService;
    private final RestTemplate restTemplate;

    @Value("${audit.anchor-dir:./audit-anchors}")
    private String anchorDir;

    @Value("${audit.anchor-webhook:}")
    private String webhook;

    public AuditAnchorService(AuditLogService auditLogService, RestTemplate restTemplate) {
        this.auditLogService = auditLogService;
        this.restTemplate = restTemplate;
    }

    @Scheduled(cron = "0 40 3 * * ?")
    public void anchorDaily() {
        try {
            anchorNow();
        } catch (Exception ex) {
            log.error("审计链外锚失败（不影响业务）：{}", ex.getMessage());
        }
    }

    public Map<String, Object> anchorNow() {
        AuditLog tip = auditLogService.getOne(new LambdaQueryWrapper<AuditLog>()
                .isNotNull(AuditLog::getEntryHash)
                .orderByDesc(AuditLog::getId).last("LIMIT 1"), false);
        Map<String, Object> anchor = new HashMap<>();
        anchor.put("anchoredAt", LocalDateTime.now().withNano(0).toString());
        anchor.put("auditTotal", auditLogService.count());
        anchor.put("lastId", tip == null ? null : tip.getId());
        anchor.put("lastHash", tip == null ? null : tip.getEntryHash());
        try {
            Path dir = Paths.get(anchorDir).toAbsolutePath().normalize();
            Files.createDirectories(dir);
            Path file = dir.resolve("anchor-" + LocalDate.now() + ".jsonl");
            String line = toJson(anchor) + System.lineSeparator();
            Files.write(file, line.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            anchor.put("file", file.toString());
        } catch (Exception ex) {
            log.error("审计外锚文件写入失败：{}", ex.getMessage());
            anchor.put("fileError", ex.getMessage());
        }
        if (webhook != null && !webhook.isBlank()) {
            try {
                restTemplate.postForEntity(webhook, anchor, String.class);
                anchor.put("webhook", "SENT");
            } catch (Exception ex) {
                log.warn("审计外锚 Webhook 发送失败（本地锚点已保留）：{}", ex.getMessage());
                anchor.put("webhook", "FAILED");
            }
        }
        return anchor;
    }

    private static String toJson(Map<String, Object> value) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : value.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":");
            if (e.getValue() == null) sb.append("null");
            else sb.append('"').append(String.valueOf(e.getValue()).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return sb.append('}').toString();
    }
}