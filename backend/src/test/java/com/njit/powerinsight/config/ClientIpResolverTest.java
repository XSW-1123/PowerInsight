package com.njit.powerinsight.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClientIpResolverTest {

    @Test
    void cidr_matching_accepts_only_declared_proxy_networks() {
        assertThat(ClientIpResolver.cidrContains("172.16.0.0/12", "172.20.5.9")).isTrue();
        assertThat(ClientIpResolver.cidrContains("10.0.0.0/8", "10.1.2.3")).isTrue();
        assertThat(ClientIpResolver.cidrContains("127.0.0.1/32", "127.0.0.1")).isTrue();
        assertThat(ClientIpResolver.cidrContains("172.16.0.0/12", "192.168.1.1")).isFalse();
        assertThat(ClientIpResolver.cidrContains("10.0.0.0/8", "8.8.8.8")).isFalse();
        assertThat(ClientIpResolver.cidrContains("bad-cidr", "10.0.0.1")).isFalse();
    }
}