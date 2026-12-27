package com.example.media.registry.database;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/**
 * The media deployment's region identity and database region configuration
 * ({@code media.region}, {@code media.database.primary-region}, {@code media.database.regions}).
 *
 * <p>{@code media.region} is the region of this deployment: the CockroachDB locality of its
 * nodes, the gateway region assertion of startup, and the home region of its assets. The database
 * regions list includes the primary region; the defaults make a single-region deployment
 * ({@code test}) require no extra configuration.</p>
 */
@ConfigurationProperties(prefix = "media")
public record MediaRegionProperties(
        @Nullable String region,
        @Nullable Database database
) {
    public MediaRegionProperties {
        var localRegion = blank(region) ? "test" : region.trim();
        var requestedPrimary = database == null ? null : database.primaryRegion();
        var primaryRegion = blank(requestedPrimary) ? localRegion : requestedPrimary.trim();
        var configuredRegions = new ArrayList<String>();
        if (database != null && database.regions() != null) {
            for (var name : database.regions()) {
                if (!blank(name))
                    configuredRegions.add(name.trim());
            }
        }
        if (configuredRegions.isEmpty())
            configuredRegions.add(primaryRegion);
        if (!configuredRegions.contains(primaryRegion))
            throw new IllegalArgumentException(
                    "media.database.primary-region '" + primaryRegion
                            + "' must be one of media.database.regions " + configuredRegions);
        if (!configuredRegions.contains(localRegion))
            throw new IllegalArgumentException(
                    "media.region '" + localRegion
                            + "' must be one of media.database.regions " + configuredRegions);
        if (new HashSet<>(configuredRegions).size() != configuredRegions.size())
            throw new IllegalArgumentException(
                    "media.database.regions must not contain duplicates: " + configuredRegions);
        region = localRegion;
        database = new Database(primaryRegion, List.copyOf(configuredRegions));
    }

    public record Database(String primaryRegion, List<String> regions) {
        public Database {
            Objects.requireNonNull(primaryRegion, "primaryRegion");
            regions = List.copyOf(Objects.requireNonNull(regions, "regions"));
        }
    }

    public static MediaRegionProperties defaults() {
        return new MediaRegionProperties(null, null);
    }

    private static boolean blank(@Nullable String value) {
        return value == null || value.isBlank();
    }
}
