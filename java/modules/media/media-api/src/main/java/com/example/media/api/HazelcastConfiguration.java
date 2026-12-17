package com.example.media.api;

import com.hazelcast.config.Config;
import com.hazelcast.config.MapConfig;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import org.jspecify.annotations.NullMarked;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * The embedded regional Hazelcast instance used for upload-permission use counters. The instance
 * joins its configured region cluster over TCP when members are set, otherwise runs as a single
 * node; the usage map keeps one backup inside the region.
 */
@Configuration
@NullMarked
public class HazelcastConfiguration {

    @Bean(destroyMethod = "shutdown")
    HazelcastInstance hazelcastInstance(
            @Value("${media.hazelcast.cluster-name:media-api}") String clusterName,
            @Value("${media.hazelcast.tcp-ip-members:}") List<String> tcpIpMembers,
            @Value("${media.hazelcast.backup-count:1}") int backupCount
    ) {
        var config = new Config();
        config.setClusterName(clusterName);
        config.setProperty("hazelcast.logging.type", "slf4j");
        config.getNetworkConfig().setPortAutoIncrement(true);
        var join = config.getNetworkConfig().getJoin();
        join.getMulticastConfig().setEnabled(false);
        if (tcpIpMembers.isEmpty()) {
            join.getTcpIpConfig().setEnabled(false);
        } else {
            join.getTcpIpConfig().setEnabled(true).setMembers(tcpIpMembers);
        }
        var uses = new MapConfig("upload-permission-uses");
        uses.setBackupCount(Math.max(0, backupCount));
        config.addMapConfig(uses);
        return Hazelcast.newHazelcastInstance(config);
    }
}
