package com.example.media.registry;

import java.util.List;
import java.util.UUID;

/**
 * SQL statements and readers for the real migrated media schema: the insert statements used to
 * assert {@code EXPLAIN INSERT} plans and constraint behavior, and the cleanup scan query.
 */
final class RealSchemaSql {

    private RealSchemaSql() {
    }

    static String insertAsset(String region, UUID id) {
        return "INSERT INTO stored_asset (region, id, home_region, object_bucket, directory, "
                + "entry_point, content_type, bytes, delivery_protocol, status, objects) VALUES ('"
                + region + "', '" + id + "', 'home-" + region
                + "', 'media', false, 'original.jpg', 'image/jpeg', 42, 'IMAGE', 'READY', "
                + "ARRAY['original.jpg'])";
    }

    static String insertAssetWithoutRegion(UUID id, String homeRegion) {
        return "INSERT INTO stored_asset (id, home_region, object_bucket, directory, entry_point, "
                + "content_type, bytes, delivery_protocol, status, objects) VALUES ('" + id
                + "', '" + homeRegion
                + "', 'media', false, 'original.jpg', 'image/jpeg', 42, 'IMAGE', 'READY', "
                + "ARRAY['original.jpg'])";
    }

    static String insertImageMetadata(String region, UUID assetId) {
        return "INSERT INTO image_metadata (region, asset_id, resolution_x, resolution_y) VALUES ('"
                + region + "', '" + assetId + "', 10, 20)";
    }

    static String insertUpload(String region, UUID uploadId, UUID assetId) {
        return "INSERT INTO upload (id, region, asset_id) VALUES ('" + uploadId + "', '"
                + region + "', '" + assetId + "')";
    }

    static String insertVariant(String region, UUID uploadId, UUID transformationId,
                                UUID versionId, UUID assetId) {
        return "INSERT INTO variant (region, upload_id, named_transformation_id, "
                + "transformation_version_id, asset_id) VALUES ('" + region + "', '"
                + uploadId + "', '" + transformationId + "', '" + versionId + "', '"
                + assetId + "')";
    }

    static String insertNamedTransformation(UUID id, String name) {
        return "INSERT INTO named_transformations (id, name) VALUES ('" + id + "', '" + name + "')";
    }

    static String insertTransformationVersion(UUID id, UUID transformationId) {
        return "INSERT INTO transformation_versions (id, named_transformation_id, operations) "
                + "VALUES ('" + id + "', '" + transformationId + "', '{}'::jsonb)";
    }

    static String cleanupScan(String region) {
        return "SELECT * FROM stored_asset WHERE region = '" + region
                + "' AND status = 'DELETED' AND created_at > now() ORDER BY created_at LIMIT 100";
    }

    static String planText(List<String> plan) {
        return String.join("\n", plan);
    }
}
