package com.example.media.videoworker;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The context smoke test: the fully wired worker context loads with the real Minio object store.
 * The object storage is not contacted at startup (reconciliation is off and the Minio clients
 * connect lazily) and the ffmpeg adapter resolves the binaries on first use, so this runs on a host
 * without them. The worker has no database and no migrations.
 */
@SpringBootTest
class ApplicationTest {

    @Autowired
    Environment environment;

    @Test
    void contextLoads() {
    }

    @Test
    void listenerBackpressureAndTransformLimitAreExplicit() {
        assertThat(environment.getProperty("spring.rabbitmq.listener.simple.prefetch")).isEqualTo("1");
        assertThat(environment.getProperty("spring.rabbitmq.listener.simple.concurrency")).isEqualTo("1");
        assertThat(environment.getProperty("spring.rabbitmq.listener.simple.max-concurrency")).isEqualTo("1");
        assertThat(environment.getProperty("spring.rabbitmq.listener.simple.default-requeue-rejected"))
                .isEqualTo("false");
        assertThat(environment.getProperty("media.worker.max-concurrent-transforms")).isEqualTo("1");
        assertThat(environment.getProperty("media.worker.acquire-timeout-ms")).isEqualTo("30000");
    }
}
