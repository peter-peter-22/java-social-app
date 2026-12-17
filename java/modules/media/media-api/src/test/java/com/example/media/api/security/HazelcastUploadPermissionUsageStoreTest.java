package com.example.media.api.security;

import com.example.media.contract.upload.UploadPermissionExhaustedException;
import com.example.media.contract.upload.UploadPermissionId;
import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HazelcastUploadPermissionUsageStoreTest {
    @Test
    void enforcesTheMaximumUseBudgetAtomically() {
        var config = new Config();
        config.setClusterName("usage-test-" + UUID.randomUUID());
        config.getNetworkConfig().getJoin().getMulticastConfig().setEnabled(false);
        config.getNetworkConfig().getJoin().getTcpIpConfig().setEnabled(false);
        var instance = Hazelcast.newHazelcastInstance(config);
        try {
            var store = new HazelcastUploadPermissionUsageStore(instance);
            var id = new UploadPermissionId(UUID.randomUUID());
            for (int i = 0; i < 3; i++)
                store.consume(id, 3, Duration.ofMinutes(10));

            assertThatThrownBy(() -> store.consume(id, 3, Duration.ofMinutes(10)))
                    .isInstanceOf(UploadPermissionExhaustedException.class);
        } finally {
            instance.shutdown();
        }
    }
}
