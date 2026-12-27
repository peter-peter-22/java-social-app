package com.example.object_storage.reconciliation;

import com.example.object_storage.regional.MinioConfig;
import com.example.object_storage.regional.MinioProperties;
import io.minio.MinioClient;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Reconciliation configures only the local site: the deployment of one region owns the staging and
 * media buckets of that region and never touches a peer's buckets.
 */
class ReconciliationManagerTest {

    @Test
    void appliesEveryConfigurationOnlyToTheHomeRegionClient() throws Exception {
        var homeClient = mock(MinioClient.class);
        var minioConfig = mock(MinioConfig.class);
        when(minioConfig.getClient("home")).thenReturn(homeClient);
        var properties = new MinioProperties(
                "home",
                new MinioProperties.ReconciliationConfiguration(true),
                new MinioProperties.StagingConfiguration("staging", 1),
                new MinioProperties.MediaConfiguration("media"),
                List.of(region("home"), region("peer")));
        var appliedTo = new java.util.concurrent.atomic.AtomicReference<MinioClient>();
        var applied = new MinioReconciliation() {
            @Override
            public String getName() {
                return "test configuration";
            }

            @Override
            public void apply(MinioClient client) {
                appliedTo.set(client);
            }
        };

        new ReconciliationManager(new MinioReconciliation[]{applied}, minioConfig, properties)
                .applyReconciliation();

        verify(minioConfig).getClient("home");
        verify(minioConfig, never()).getClient("peer");
        verifyNoMoreInteractions(minioConfig);
        assertThat(appliedTo.get()).isSameAs(homeClient);
    }

    private static MinioProperties.MinioRegion region(String name) {
        return new MinioProperties.MinioRegion(
                name, URI.create("http://" + name + ":9000"), "key", "secret");
    }
}