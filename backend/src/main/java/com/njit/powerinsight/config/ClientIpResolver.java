package com.njit.powerinsight.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.servlet.http.HttpServletRequest;
import java.net.InetAddress;

/**
 * 可信代理链下的客户端 IP 解析。
 *
 * <p>只有 TCP 对端地址落在明确配置的代理网段时，才读取 X-Forwarded-For；
 * 并且反向代理必须覆盖（而非追加）该头。这样即使后端端口被直接访问，
 * 客户端也无法伪造 IP 绕过登录限流。
 */
@Component
public class ClientIpResolver {

    @Value("${security.trust-forwarded-header:false}")
    private boolean trustForwardedHeader;

    @Value("${security.trusted-proxy-cidrs:127.0.0.1/32,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16}")
    private String trustedProxyCidrs;

    public String resolve(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (!trustForwardedHeader || !isTrustedProxy(remote)) {
            return remote == null ? "unknown" : remote;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.trim().isEmpty()) {
            String first = forwarded.split(",")[0].trim();
            if (!first.isEmpty() && first.length() <= 64) return first;
        }
        return remote;
    }

    boolean isTrustedProxy(String ip) {
        if (ip == null || ip.isBlank()) return false;
        for (String cidr : trustedProxyCidrs.split(",")) {
            if (cidrContains(cidr.trim(), ip.trim())) return true;
        }
        return false;
    }

    /** 仅实现 IPv4 CIDR；IPv6 代理请显式加入并扩展为 InetAddress 前缀比较。 */
    static boolean cidrContains(String cidr, String ip) {
        try {
            String[] parts = cidr.split("/");
            if (parts.length != 2) return false;
            byte[] network = InetAddress.getByName(parts[0]).getAddress();
            byte[] address = InetAddress.getByName(ip).getAddress();
            if (network.length != 4 || address.length != 4) return false;
            int bits = Integer.parseInt(parts[1]);
            if (bits < 0 || bits > 32) return false;
            for (int i = 0; i < bits; i++) {
                int mask = 1 << (7 - (i % 8));
                if ((network[i / 8] & mask) != (address[i / 8] & mask)) return false;
            }
            return true;
        } catch (Exception ex) {
            return false;
        }
    }
}