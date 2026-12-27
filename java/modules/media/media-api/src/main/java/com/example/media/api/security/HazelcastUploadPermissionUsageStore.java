package com.example.media.api.security;

import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadPermissionExhaustedException;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * A regional Hazelcast map counting permission uses; entries are keyed by the upload id and expire
 * with the permission signature.
 */
@Component
@RequiredArgsConstructor
@NullMarked
public class HazelcastUploadPermissionUsageStore implements UploadPermissionUsageStore {
    static final String MAP_NAME = "upload-permission-uses";

    private final HazelcastInstance hazelcastInstance;

    @Override
    public void consume(UploadId uploadId, int maxUses, Duration ttl) {
        String key = uploadId.value().toString();
        IMap<String, Integer> map = hazelcastInstance.getMap(MAP_NAME);
        map.lock(key);
        try {
            var uses = map.get(key);
            int current = uses == null ? 0 : uses;
            if (current >= maxUses)
                throw new UploadPermissionExhaustedException("the upload permission has no remaining uses");
            long seconds = Math.max(1, ttl.toSeconds());
            map.put(key, current + 1, seconds, TimeUnit.SECONDS);
        } finally {
            map.unlock(key);
        }
    }
}
