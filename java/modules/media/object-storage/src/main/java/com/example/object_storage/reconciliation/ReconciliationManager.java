package com.example.object_storage.reconciliation;

import com.example.object_storage.regional.MinioConfig;
import com.example.object_storage.regional.MinioProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Applies the reconciliation changelist to the local site only: each region runs its own media
 * deployment and configures its own buckets. Cross-site replication is wired separately.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class ReconciliationManager {
    private final MinioReconciliation[] configurations;
    private final MinioConfig minioConfig;
    private final MinioProperties minioProperties;

    public void applyReconciliation() throws Exception {
        var region = minioProperties.homeRegion();
        log.info("Applying {} configurations to the local region '{}'", configurations.length, region);
        var client = minioConfig.getClient(region);
        for (var configuration : configurations) {
            try {
                log.info("Applying configuration: '{}'", configuration.getName());
                configuration.apply(client);
                log.info("Applied configuration: '{}'", configuration.getName());
            } catch (Exception e) {
                log.error("Failed to apply configuration: '{}'", configuration.getName());
                throw e;
            }
        }
        log.info("Applied {} configurations", configurations.length);
    }
}
