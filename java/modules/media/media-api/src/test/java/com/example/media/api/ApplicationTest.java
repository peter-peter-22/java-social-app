package com.example.media.api;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.media.api.upload.UploadIntakeProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.util.unit.DataSize;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The context smoke test: the fully wired media API context loads against a testcontainer database.
 * The driven adapters (the JPA registry, the Minio object store, and the blocking HTTP worker call)
 * are the real ones; the external services are not contacted at startup. The Compose-backed
 * end-to-end behavior lives in the {@code integrationTest} suite, not in the normal test run.
 */
@SpringBootTest
class ApplicationTest extends CockroachIntegrationTest {

    @Autowired
    MultipartProperties multipartProperties;

    @Autowired
    UploadIntakeProperties uploadIntakeProperties;

    @Test
    void contextLoads() {
    }

    /**
     * The servlet parser and the upload use case must enforce the same file cap. The production
     * defaults also cover the largest social video policy (250,000,000 bytes).
     */
    @Test
    void uploadIntakeLimitsAreExplicitAndAligned() {
        assertThat(multipartProperties.getMaxFileSize()).isEqualTo(DataSize.ofMegabytes(250));
        assertThat(multipartProperties.getMaxRequestSize()).isEqualTo(DataSize.ofMegabytes(260));
        assertThat(multipartProperties.getFileSizeThreshold()).isEqualTo(DataSize.ofMegabytes(1));
        assertThat(uploadIntakeProperties.maxFileSize()).isEqualTo(multipartProperties.getMaxFileSize());
        assertThat(uploadIntakeProperties.maxRequestSize()).isEqualTo(multipartProperties.getMaxRequestSize());
        assertThat(uploadIntakeProperties.fileSizeThreshold())
                .isEqualTo(multipartProperties.getFileSizeThreshold());
        assertThat(uploadIntakeProperties.maxFileSize().toBytes()).isGreaterThanOrEqualTo(250_000_000L);
    }
}
