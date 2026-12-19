package com.njit.powerinsight.service;

import com.njit.powerinsight.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PhotoAccessServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void signed_url_opens_only_untampered_file() throws Exception {
        String rel = "202610/0123456789abcdef0123456789abcdef.png";
        Path file = tempDir.resolve(rel);
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[]{1, 2, 3});
        PhotoAccessService service = new PhotoAccessService(tempDir.toString(), "0123456789abcdef0123456789abcdef", 30);

        String url = service.signedUrl(rel);
        assertThat(url).contains("expires=").contains("signature=");
        String expires = url.replaceAll(".*expires=(\\d+).*", "$1");
        String signature = url.replaceAll(".*signature=([^&]+).*", "$1");
        assertThat(service.open(rel, expires, signature)).isNotNull();
        assertThatThrownBy(() -> service.open(rel, expires, signature + "x"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("签名");
        assertThatThrownBy(() -> service.open("../secret.jpg", expires, signature))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void path_outside_allowed_pattern_is_rejected() {
        PhotoAccessService service = new PhotoAccessService(tempDir.toString(), "0123456789abcdef0123456789abcdef", 30);
        assertThatThrownBy(() -> service.signedUrl("../../etc/passwd"))
                .isInstanceOf(BusinessException.class);
    }
}