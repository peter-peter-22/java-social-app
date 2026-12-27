package com.example.media.registry;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * The two region-column DDL shapes certified on the pinned image, both using the target media
 * schema's key layout: composite local primary keys/unique constraints/foreign keys, and the upload
 * primary key as the one global uniqueness check.
 *
 * <p>These are verification-only tables, not the production migrations (the real single-region
 * schema stays untouched until the step that rewrites it):
 * <ul>
 *   <li><strong>visible</strong>: a custom column named {@code region} of type
 *       {@code crdb_internal_region} with {@code DEFAULT gateway_region()::crdb_internal_region} and
 *       {@code LOCALITY REGIONAL BY ROW AS region}. It is visible in {@code SELECT *} and can be
 *       part of every constraint declared in {@code CREATE TABLE};</li>
 *   <li><strong>hidden</strong>: the default {@code LOCALITY REGIONAL BY ROW} shape, where
 *       CockroachDB adds the hidden {@code crdb_region} column with
 *       {@code DEFAULT default_to_database_primary_region(gateway_region())::crdb_internal_region}.
 *       It can still be named in constraints at {@code CREATE TABLE} time, but not in
 *       {@code ALTER TABLE ... ADD CONSTRAINT} (measured by the cockroach-db suite: {@code 0A000}).</li>
 * </ul>
 *
 * <p>The upload table carries a local {@code UNIQUE (region, id)} so the variant's composite
 * foreign key can reference it; without it the foreign key has no matching unique index. The local
 * unique creates no {@code EXPLAIN INSERT} uniqueness check (it is local); the upload primary key
 * stays the only global check.
 */
final class RegionColumnSpikeSchema {

    static final String VISIBLE_ASSET = "verify_asset";
    static final String VISIBLE_IMAGE_METADATA = "verify_image_metadata";
    static final String VISIBLE_UPLOAD = "verify_upload";
    static final String VISIBLE_VARIANT = "verify_variant";

    static final String HIDDEN_ASSET = "verify_asset_hidden";
    static final String HIDDEN_IMAGE_METADATA = "verify_image_metadata_hidden";
    static final String HIDDEN_UPLOAD = "verify_upload_hidden";
    static final String HIDDEN_VARIANT = "verify_variant_hidden";

    private RegionColumnSpikeSchema() {
    }

    static void createVisible(Connection connection) throws SQLException {
        for (String sql : visibleStatements()) {
            MediaRegistryVerificationCluster.execute(connection, sql);
        }
    }

    static List<String> visibleStatements() {
        return List.of(
                """
                create table verify_asset (
                    region crdb_internal_region not null default gateway_region()::crdb_internal_region,
                    id uuid not null,
                    home_region varchar(50) not null,
                    primary key (region, id)
                ) locality regional by row as region
                """,
                """
                create table verify_image_metadata (
                    region crdb_internal_region not null default gateway_region()::crdb_internal_region,
                    asset_id uuid not null,
                    resolution_x integer not null,
                    resolution_y integer not null,
                    primary key (region, asset_id),
                    foreign key (region, asset_id) references verify_asset (region, id) on delete cascade
                ) locality regional by row as region
                """,
                """
                create table verify_upload (
                    id uuid primary key,
                    region crdb_internal_region not null default gateway_region()::crdb_internal_region,
                    asset_id uuid not null,
                    unique (region, asset_id),
                    unique (region, id),
                    foreign key (region, asset_id) references verify_asset (region, id)
                ) locality regional by row as region
                """,
                """
                create table verify_variant (
                    region crdb_internal_region not null default gateway_region()::crdb_internal_region,
                    upload_id uuid not null,
                    named_transformation_id uuid not null,
                    asset_id uuid not null,
                    primary key (region, upload_id, named_transformation_id),
                    unique (region, asset_id),
                    foreign key (region, upload_id) references verify_upload (region, id),
                    foreign key (region, asset_id) references verify_asset (region, id)
                ) locality regional by row as region
                """);
    }

    static void createHidden(Connection connection) throws SQLException {
        for (String sql : hiddenStatements()) {
            MediaRegistryVerificationCluster.execute(connection, sql);
        }
    }

    static List<String> hiddenStatements() {
        return List.of(
                """
                create table verify_asset_hidden (
                    id uuid not null,
                    home_region varchar(50) not null,
                    primary key (crdb_region, id)
                ) locality regional by row
                """,
                """
                create table verify_image_metadata_hidden (
                    asset_id uuid not null,
                    resolution_x integer not null,
                    resolution_y integer not null,
                    primary key (crdb_region, asset_id),
                    foreign key (crdb_region, asset_id) references verify_asset_hidden (crdb_region, id) on delete cascade
                ) locality regional by row
                """,
                """
                create table verify_upload_hidden (
                    id uuid primary key,
                    asset_id uuid not null,
                    unique (crdb_region, asset_id),
                    unique (crdb_region, id),
                    foreign key (crdb_region, asset_id) references verify_asset_hidden (crdb_region, id)
                ) locality regional by row
                """,
                """
                create table verify_variant_hidden (
                    upload_id uuid not null,
                    named_transformation_id uuid not null,
                    asset_id uuid not null,
                    primary key (crdb_region, upload_id, named_transformation_id),
                    unique (crdb_region, asset_id),
                    foreign key (crdb_region, upload_id) references verify_upload_hidden (crdb_region, id),
                    foreign key (crdb_region, asset_id) references verify_asset_hidden (crdb_region, id)
                ) locality regional by row
                """);
    }
}

