package com.example.media.registry;

import com.example.media.spike.HiddenAssetEntity;
import com.example.media.spike.HiddenAssetRepository;
import com.example.media.spike.SpikeApplication;
import com.example.media.spike.VisibleAssetEntity;
import com.example.media.spike.VisibleAssetRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.example.media.registry.MediaRegistryVerificationCluster.NODE_A;
import static com.example.media.registry.MediaRegistryVerificationCluster.NODE_B;
import static com.example.media.registry.MediaRegistryVerificationCluster.NODE_C;
import static com.example.media.registry.MediaRegistryVerificationCluster.REGION_A;
import static com.example.media.registry.MediaRegistryVerificationCluster.REGION_B;
import static com.example.media.registry.MediaRegistryVerificationCluster.REGION_C;
import static com.example.media.registry.MediaRegistryVerificationCluster.execute;
import static com.example.media.registry.MediaRegistryVerificationCluster.probe;
import static com.example.media.registry.MediaRegistryVerificationCluster.rows;
import static com.example.media.registry.MediaRegistryVerificationCluster.singleLong;
import static com.example.media.registry.MediaRegistryVerificationCluster.singleString;
import static com.example.media.registry.VerificationSql.column;
import static com.example.media.registry.VerificationSql.columnNames;
import static com.example.media.registry.VerificationSql.expectSqlState;
import static com.example.media.registry.VerificationSql.explainInsert;
import static com.example.media.registry.VerificationSql.fkChecks;
import static com.example.media.registry.VerificationSql.selectedColumnLabels;
import static com.example.media.registry.VerificationSql.showCreate;
import static com.example.media.registry.VerificationSql.uniquenessChecks;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Certificate suite for the media registry's CockroachDB multi-region mechanics on the pinned image
 * {@code cockroachdb/cockroach:v25.3.2}.
 *
 * <p>It is the media-specific companion of the black-box {@code :cockroach-db:serviceVerificationTest}
 * suite: three nodes, one per region, one multi-region database, real Liquibase migrations, real
 * Hibernate validation and repository CRUD. In this order it certifies:
 *
 * <ol>
 *   <li>the three-region declarations and the real registry migrations on the multi-region
 *       database: the changelog applies, Hibernate {@code ddl-auto: validate} passes and the real
 *       repository ports do CRUD;</li>
 *   <li>the visible custom {@code region} column shape ({@code LOCALITY REGIONAL BY ROW AS region})
 *       with composite {@code (region, ...)} primary keys/unique constraints/foreign keys declared
 *       in {@code CREATE TABLE}, and row homing by gateway region;</li>
 *   <li>the hidden {@code crdb_region} shape with the same composite constraints at
 *       {@code CREATE TABLE}, the hidden column's defaults and its invisibility in
 *       {@code SELECT *};</li>
 *   <li>{@code EXPLAIN INSERT}: zero uniqueness checks on the asset/metadata/variant indexes and
 *       exactly one on the upload primary key, for both shapes;</li>
 *   <li>duplicate-key behavior: a local duplicate asset id is rejected, the same asset id in
 *       another region is a different asset, a cross-region duplicate upload id is rejected with
 *       {@code 23505}, the local upload {@code (region, asset_id)} duplicate is rejected, metadata
 *       cascades on asset delete, and a composite foreign key rejects cross-region references;</li>
 *   <li>Hibernate {@code ddl-auto: validate} and Spring Data repository CRUD with the region
 *       column: a composite {@code (region, id)} entity on the visible column and a read-only
 *       {@code crdb_region} mapping on the hidden column.</li>
 * </ol>
 *
 * <p>Run with {@code ./gradlew :media-registry:serviceVerificationTest}; the suite is not part of
 * {@code check}. Rules and measured results are recorded in {@code src/serviceVerificationTest/AGENTS.md}.
 *
 * <p>Results measured on v25.3.2: both region-column shapes create with composite constraints in
 * {@code CREATE TABLE} (the visible column needs {@code gateway_region()::crdb_internal_region}
 * as its default); {@code EXPLAIN INSERT} shows 0 uniqueness checks for asset/metadata/variant and
 * 1 for the upload primary key; cross-region duplicate uploads and local duplicates fail
 * {@code 23505}; Hibernate 7.2.19 validates a {@code String} mapping of {@code crdb_internal_region}
 * with composite {@code (region, id)} CRUD; the real migrations apply on the three-region database
 * and default to {@code REGIONAL BY TABLE IN PRIMARY REGION}; metadata cascades and cross-region
 * composite FKs fail {@code 23503}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MediaRegistryMultiRegionVerificationTest {

    private static final String MEDIA_DB = "media_verify";

    private MediaRegistryVerificationCluster cluster;

    @BeforeAll
    void startClusterAndCreateDatabase() {
        cluster = MediaRegistryVerificationCluster.startThreeRegions();
        try (Connection connection = cluster.connect(NODE_A, "defaultdb")) {
            execute(connection, "CREATE DATABASE " + MEDIA_DB);
            execute(connection, "ALTER DATABASE " + MEDIA_DB + " SET PRIMARY REGION '" + REGION_A + "'");
            execute(connection, "ALTER DATABASE " + MEDIA_DB + " ADD REGION '" + REGION_B + "'");
            execute(connection, "ALTER DATABASE " + MEDIA_DB + " ADD REGION '" + REGION_C + "'");
            execute(connection, "ALTER DATABASE " + MEDIA_DB + " SURVIVE ZONE FAILURE");
        } catch (SQLException e) {
            System.out.println(cluster.diagnostics("setup"));
            cluster.close();
            throw new IllegalStateException("verification setup failed: " + e.getMessage(), e);
        } catch (RuntimeException | Error e) {
            System.out.println(cluster.diagnostics("setup"));
            cluster.close();
            throw e;
        }
    }

    @AfterAll
    void stopCluster() {
        if (cluster != null) {
            cluster.close();
        }
    }

    private Connection mediaDatabase() {
        return cluster.connect(NODE_A, MEDIA_DB);
    }


    private ConfigurableApplicationContext bootRealRegistryContext(String database) {
        return new SpringApplicationBuilder(VerificationApplication.class)
                .web(WebApplicationType.NONE)
                .logStartupInfo(false)
                .properties(
                        "spring.datasource.url=" + cluster.jdbcUrl(NODE_A, database),
                        "spring.datasource.username=root",
                        "spring.datasource.password=",
                        "spring.datasource.hikari.connection-test-query=SELECT 1",
                        "spring.jpa.hibernate.ddl-auto=validate",
                        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.PostgreSQLDialect",
                        "spring.liquibase.change-log=classpath:db/db.changelog-master.yaml",
                        "spring.liquibase.enabled=true",
                        "spring.main.banner-mode=off",
                        "logging.level.root=WARN")
                .run();
    }

    private ConfigurableApplicationContext bootSpikeContext() {
        return new SpringApplicationBuilder(SpikeApplication.class)
                .web(WebApplicationType.NONE)
                .logStartupInfo(false)
                .properties(
                        "spring.datasource.url=" + cluster.jdbcUrl(NODE_A, MEDIA_DB),
                        "spring.datasource.username=root",
                        "spring.datasource.password=",
                        "spring.jpa.hibernate.ddl-auto=validate",
                        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.PostgreSQLDialect",
                        "spring.liquibase.enabled=false",
                        "spring.main.banner-mode=off",
                        "logging.level.root=WARN")
                .run();
    }


    @Test
    @Order(1)
    void realMigrationsValidateAndRepositoriesWorkOnThreeRegions() throws Exception {
        try (Connection connection = cluster.connect(NODE_A, "defaultdb")) {
            assertThat(singleString(connection, "SELECT version()"))
                    .startsWith("CockroachDB CCL v25.3.2");
            List<Map<String, String>> regions = rows(connection,
                    "SHOW REGIONS FROM DATABASE " + MEDIA_DB);
            assertThat(regions).hasSize(3);
            assertThat(regions).extracting(row -> row.get("region"))
                    .containsExactlyInAnyOrder(REGION_A, REGION_B, REGION_C);
            Map<String, String> primary = regions.stream()
                    .filter(row -> "t".equals(row.get("primary")))
                    .findFirst()
                    .orElseThrow();
            assertThat(primary.get("region")).isEqualTo(REGION_A);
            probe("three_region_database", "regions=" + REGION_A + "," + REGION_B + "," + REGION_C
                    + " primary=" + REGION_A + " survival=SURVIVE ZONE FAILURE");
        }

        // The real registry context runs the production Liquibase changelog and Hibernate
        // ddl-auto: validate against the three-region database.
        try (ConfigurableApplicationContext context = bootRealRegistryContext(MEDIA_DB)) {
            try (Connection connection = mediaDatabase()) {
                for (String table : List.of("stored_asset", "image_metadata", "video_metadata",
                        "upload", "variant", "named_transformations", "transformation_versions")) {
                    assertThat(showCreate(connection, table))
                            .as("SHOW CREATE TABLE %s", table)
                            .contains("LOCALITY REGIONAL BY TABLE IN PRIMARY REGION");
                }
                probe("real_migrations_three_region",
                        "applied; tables default to REGIONAL BY TABLE IN PRIMARY REGION");
            }
            RegistryCrudProbe.assertCrud(context, REGION_A);
            probe("real_registry_crud_three_region",
                    "transformation/asset/metadata/upload/variant CRUD ok");
        }
    }


    @Test
    @Order(2)
    void visibleRegionColumnSupportsCompositeKeysAndGatewayHoming() throws Exception {
        try (Connection connection = mediaDatabase()) {
            RegionColumnSpikeSchema.createVisible(connection);
            Shape shape = visibleShape();

            Map<String, String> regionColumn = column(connection, shape.asset, "region");
            assertThat(regionColumn.get("is_hidden")).isEqualTo("f");
            assertThat(regionColumn.get("data_type")).contains("crdb_internal_region");
            assertThat(columnNames(connection, shape.asset)).doesNotContain("crdb_region");

            String assetTable = showCreate(connection, shape.asset);
            assertThat(assetTable).contains("region public.crdb_internal_region NOT NULL DEFAULT "
                    + "gateway_region()::public.crdb_internal_region");
            assertThat(assetTable).contains("PRIMARY KEY (region ASC, id ASC)");
            assertThat(assetTable).contains("LOCALITY REGIONAL BY ROW AS region");

            assertThat(showCreate(connection, shape.metadata))
                    .contains("FOREIGN KEY (region, asset_id) REFERENCES public."
                            + shape.asset + "(region, id) ON DELETE CASCADE");
            String uploadTable = showCreate(connection, shape.upload);
            assertThat(uploadTable).contains("PRIMARY KEY (id ASC)");
            assertThat(uploadTable).contains("UNIQUE INDEX " + shape.upload
                    + "_region_asset_id_key (region ASC, asset_id ASC)");
            assertThat(uploadTable).contains("UNIQUE INDEX " + shape.uploadRegionIdKey
                    + " (region ASC, id ASC)");
            assertThat(uploadTable).contains("FOREIGN KEY (region, asset_id) REFERENCES public."
                    + shape.asset + "(region, id)");
            String variantTable = showCreate(connection, shape.variant);
            assertThat(variantTable).contains(
                    "PRIMARY KEY (region ASC, upload_id ASC, named_transformation_id ASC)");
            assertThat(variantTable).contains("UNIQUE INDEX " + shape.variant
                    + "_region_asset_id_key (region ASC, asset_id ASC)");

            // Row homing by gateway: the default region is the gateway node's region.
            UUID viaB = insertAssetWithoutRegion(NODE_B, shape, "home-b");
            assertThat(regionOf(connection, shape, viaB)).isEqualTo(REGION_B);
            UUID viaC = insertAssetWithoutRegion(NODE_C, shape, "home-c");
            assertThat(regionOf(connection, shape, viaC)).isEqualTo(REGION_C);
            // An explicit region wins over the gateway.
            UUID explicit = UUID.randomUUID();
            execute(connection, insertAsset(shape, REGION_C, explicit));
            assertThat(regionOf(connection, shape, explicit)).isEqualTo(REGION_C);

            probe("visible_region_column", "composite PK/unique/FK in CREATE TABLE; gateway homing "
                    + "region-b and region-c; explicit region kept");
        }
    }

    @Test
    @Order(3)
    void hiddenCrdbRegionSupportsCompositeKeysAndStaysHiddenFromSelectStar() throws Exception {
        try (Connection connection = mediaDatabase()) {
            RegionColumnSpikeSchema.createHidden(connection);
            Shape shape = hiddenShape();

            Map<String, String> hiddenColumn = column(connection, shape.asset, "crdb_region");
            assertThat(hiddenColumn.get("is_hidden")).isEqualTo("t");
            assertThat(hiddenColumn.get("data_type")).contains("crdb_internal_region");
            assertThat(hiddenColumn.get("column_default"))
                    .contains("default_to_database_primary_region(gateway_region())");
            assertThat(columnNames(connection, shape.asset)).contains("crdb_region");

            String assetTable = showCreate(connection, shape.asset);
            assertThat(assetTable).contains("crdb_region public.crdb_internal_region NOT VISIBLE NOT NULL "
                    + "DEFAULT default_to_database_primary_region(gateway_region())::public.crdb_internal_region");
            assertThat(assetTable).contains("PRIMARY KEY (crdb_region ASC, id ASC)");
            assertThat(assetTable).contains("LOCALITY REGIONAL BY ROW");

            String uploadTable = showCreate(connection, shape.upload);
            assertThat(uploadTable).contains("PRIMARY KEY (id ASC)");
            assertThat(uploadTable).contains("UNIQUE INDEX " + shape.upload
                    + "_crdb_region_asset_id_key (crdb_region ASC, asset_id ASC)");
            assertThat(uploadTable).contains("UNIQUE INDEX " + shape.uploadRegionIdKey
                    + " (crdb_region ASC, id ASC)");

            UUID viaB = insertAssetWithoutRegion(NODE_B, shape, "home-b");
            assertThat(regionOf(connection, shape, viaB)).isEqualTo(REGION_B);
            assertThat(selectedColumnLabels(connection, "SELECT * FROM " + shape.asset + " LIMIT 1"))
                    .doesNotContain("crdb_region");
            assertThat(selectedColumnLabels(connection,
                    "SELECT crdb_region FROM " + shape.asset + " LIMIT 1"))
                    .contains("crdb_region");

            probe("hidden_crdb_region", "composite PK/unique/FK in CREATE TABLE; invisible in SELECT *; "
                    + "gateway homing region-b");
        }
    }


    @Test
    @Order(4)
    void explainInsertShowsZeroLocalUniquenessChecksAndOnlyTheUploadPrimaryKey() throws Exception {
        try (Connection connection = mediaDatabase()) {
            assertExplainChecks(connection, visibleShape());
            assertExplainChecks(connection, hiddenShape());
        }
    }

    private void assertExplainChecks(Connection connection, Shape shape) throws SQLException {
        UUID asset = UUID.randomUUID();
        UUID upload = UUID.randomUUID();
        UUID variantAsset = UUID.randomUUID();
        UUID transformation = UUID.randomUUID();

        List<String> assetPlan = explainInsert(connection, insertAsset(shape, REGION_A, asset));
        List<String> metadataPlan = explainInsert(connection, insertMetadata(shape, REGION_A, asset));
        List<String> uploadPlan = explainInsert(connection, insertUpload(shape, REGION_A, upload, asset));
        List<String> variantPlan = explainInsert(connection,
                insertVariant(shape, REGION_A, upload, transformation, variantAsset));

        assertThat(uniquenessChecks(assetPlan)).as("asset insert: %s", assetPlan).isEmpty();
        assertThat(uniquenessChecks(metadataPlan)).as("metadata insert: %s", metadataPlan).isEmpty();
        assertThat(uniquenessChecks(variantPlan)).as("variant insert: %s", variantPlan).isEmpty();
        assertThat(uniquenessChecks(uploadPlan))
                .as("upload insert: %s", uploadPlan)
                .containsExactly("uniqueness check: " + shape.upload + "@" + shape.uploadKey);

        // Foreign-key checks are local lookups into region-prefixed indexes, not uniqueness checks.
        assertThat(fkChecks(metadataPlan))
                .containsExactly("FK check: " + shape.asset + "@" + shape.assetKey);
        assertThat(fkChecks(variantPlan)).containsExactlyInAnyOrder(
                "FK check: " + shape.upload + "@" + shape.uploadRegionIdKey,
                "FK check: " + shape.asset + "@" + shape.assetKey);
        assertThat(fkChecks(uploadPlan))
                .containsExactly("FK check: " + shape.asset + "@" + shape.assetKey);

        probe("explain_insert_" + shape.label,
                "uniqueness checks asset=0 metadata=0 variant=0 upload=1 (" + shape.uploadKey
                        + "); FK checks target region-prefixed indexes");
    }

    @Test
    @Order(5)
    void localGlobalUniquenessAndForeignKeysBehaveAsDesigned() throws Exception {
        try (Connection connection = mediaDatabase()) {
            assertDuplicateAndForeignKeyBehavior(connection, visibleShape());
            assertDuplicateAndForeignKeyBehavior(connection, hiddenShape());
        }
    }

    private void assertDuplicateAndForeignKeyBehavior(Connection connection, Shape shape)
            throws SQLException {
        UUID assetId = UUID.randomUUID();
        execute(connection, insertAsset(shape, REGION_A, assetId));

        expectSqlState(connection, insertAsset(shape, REGION_A, assetId), "23505", shape.assetKey);

        // The same asset id homed in another region is a different asset.
        execute(connection, insertAsset(shape, REGION_B, assetId));
        assertThat(singleLong(connection, "SELECT count(*) FROM " + shape.asset
                + " WHERE id = '" + assetId + "'")).isEqualTo(2);
        assertThat(singleLong(connection, "SELECT count(*) FROM " + shape.asset + " WHERE "
                + shape.regionColumn + " = '" + REGION_A + "' AND id = '" + assetId + "'")).isEqualTo(1);

        // The upload primary key is the single global unique check.
        UUID uploadId = UUID.randomUUID();
        execute(connection, insertUpload(shape, REGION_A, uploadId, assetId));
        UUID assetInB = UUID.randomUUID();
        execute(connection, insertAsset(shape, REGION_B, assetInB));
        expectSqlState(connection, insertUpload(shape, REGION_B, uploadId, assetInB),
                "23505", shape.uploadKey);
        assertThat(singleLong(connection, "SELECT count(*) FROM " + shape.upload
                + " WHERE id = '" + uploadId + "'")).isEqualTo(1);

        // The local upload (region, asset_id) unique rejects a second upload of the same local asset.
        UUID secondUpload = UUID.randomUUID();
        expectSqlState(connection, insertUpload(shape, REGION_A, secondUpload, assetId),
                "23505", "asset_id_key");

        // ON DELETE CASCADE on the metadata row.
        UUID cascadingAsset = UUID.randomUUID();
        execute(connection, insertAsset(shape, REGION_A, cascadingAsset));
        execute(connection, insertMetadata(shape, REGION_A, cascadingAsset));
        assertThat(metadataCount(connection, shape, REGION_A, cascadingAsset)).isEqualTo(1);
        execute(connection, "DELETE FROM " + shape.asset + " WHERE " + shape.regionColumn
                + " = '" + REGION_A + "' AND id = '" + cascadingAsset + "'");
        assertThat(metadataCount(connection, shape, REGION_A, cascadingAsset)).isZero();

        // A composite foreign key rejects a reference across regions.
        UUID regionOnlyAsset = UUID.randomUUID();
        execute(connection, insertAsset(shape, REGION_A, regionOnlyAsset));
        expectSqlState(connection, insertMetadata(shape, REGION_B, regionOnlyAsset), "23503", null);
        // An asset referenced by an upload cannot be deleted (no cascade on the upload FK).
        expectSqlState(connection, "DELETE FROM " + shape.asset + " WHERE " + shape.regionColumn
                + " = '" + REGION_A + "' AND id = '" + assetId + "'", "23503", null);

        probe("duplicate_and_fk_" + shape.label,
                "local duplicate asset 23505; same id in two regions allowed; cross-region duplicate "
                        + "upload 23505; local upload asset duplicate 23505; metadata cascade ok; "
                        + "cross-region FK 23503; referenced asset delete 23503");
    }


    @Test
    @Order(6)
    void hibernateValidatesAndRepositoriesCrudWithTheRegionColumn() throws Exception {
        try (ConfigurableApplicationContext context = bootSpikeContext()) {
            var visibleRepository = context.getBean(VisibleAssetRepository.class);
            var hiddenRepository = context.getBean(HiddenAssetRepository.class);

            // Visible custom region column: explicit region, composite (region, id) key,
            // region-scoped queries.
            UUID visibleId = UUID.randomUUID();
            visibleRepository.saveAndFlush(new VisibleAssetEntity(REGION_B, visibleId, "home-b"));
            var key = new VisibleAssetEntity.Key(REGION_B, visibleId);
            assertThat(visibleRepository.findById(key)).isPresent();
            assertThat(visibleRepository.findByRegionAndId(REGION_B, visibleId)).isPresent();
            assertThat(visibleRepository.findByRegionAndId(REGION_A, visibleId)).isEmpty();
            assertThat(visibleRepository.findAllByRegion(REGION_B))
                    .extracting(VisibleAssetEntity::getId).contains(visibleId);
            var entity = visibleRepository.findById(key).orElseThrow();
            entity.setHomeRegion("home-b-updated");
            visibleRepository.saveAndFlush(entity);
            assertThat(visibleRepository.findById(key).orElseThrow().getHomeRegion())
                    .isEqualTo("home-b-updated");
            try (Connection connection = mediaDatabase()) {
                assertThat(singleString(connection, "SELECT region FROM "
                        + RegionColumnSpikeSchema.VISIBLE_ASSET + " WHERE id = '" + visibleId + "'"))
                        .isEqualTo(REGION_B);
            }
            visibleRepository.deleteById(key);
            assertThat(visibleRepository.findById(key)).isEmpty();

            // Hidden crdb_region: the insert leaves the region to the gateway default; the
            // read-only mapping answers region-scoped queries.
            UUID hiddenId = UUID.randomUUID();
            hiddenRepository.saveAndFlush(new HiddenAssetEntity(hiddenId, "home-a"));
            var hidden = hiddenRepository.findById(hiddenId).orElseThrow();
            assertThat(hidden.getRegion()).isEqualTo(REGION_A);
            assertThat(hiddenRepository.findByRegionAndId(REGION_A, hiddenId)).isPresent();
            assertThat(hiddenRepository.findByRegionAndId(REGION_B, hiddenId)).isEmpty();
            hiddenRepository.deleteById(hiddenId);
            assertThat(hiddenRepository.findById(hiddenId)).isEmpty();

            probe("hibernate_validate_visible_region",
                    "validate ok; composite Key(region,id) CRUD and region-scoped queries ok");
            probe("hibernate_validate_hidden_crdb_region",
                    "validate ok; read-only crdb_region mapping; insert default region=" + REGION_A);
        }
    }

    private record Shape(
            String label,
            String regionColumn,
            String asset,
            String metadata,
            String upload,
            String variant,
            String assetKey,
            String uploadKey,
            String uploadRegionIdKey) {
    }

    private static Shape visibleShape() {
        return new Shape(
                "visible",
                "region",
                RegionColumnSpikeSchema.VISIBLE_ASSET,
                RegionColumnSpikeSchema.VISIBLE_IMAGE_METADATA,
                RegionColumnSpikeSchema.VISIBLE_UPLOAD,
                RegionColumnSpikeSchema.VISIBLE_VARIANT,
                "verify_asset_pkey",
                "verify_upload_pkey",
                "verify_upload_region_id_key");
    }

    private static Shape hiddenShape() {
        return new Shape(
                "hidden",
                "crdb_region",
                RegionColumnSpikeSchema.HIDDEN_ASSET,
                RegionColumnSpikeSchema.HIDDEN_IMAGE_METADATA,
                RegionColumnSpikeSchema.HIDDEN_UPLOAD,
                RegionColumnSpikeSchema.HIDDEN_VARIANT,
                "verify_asset_hidden_pkey",
                "verify_upload_hidden_pkey",
                "verify_upload_hidden_crdb_region_id_key");
    }


    private static String insertAsset(Shape shape, String region, UUID id) {
        return "INSERT INTO " + shape.asset + " (" + shape.regionColumn
                + ", id, home_region) VALUES ('" + region + "', '" + id + "', 'home-" + region + "')";
    }

    private static String insertMetadata(Shape shape, String region, UUID assetId) {
        return "INSERT INTO " + shape.metadata + " (" + shape.regionColumn
                + ", asset_id, resolution_x, resolution_y) VALUES ('" + region + "', '"
                + assetId + "', 10, 20)";
    }

    private static String insertUpload(Shape shape, String region, UUID uploadId, UUID assetId) {
        return "INSERT INTO " + shape.upload + " (id, " + shape.regionColumn
                + ", asset_id) VALUES ('" + uploadId + "', '" + region + "', '" + assetId + "')";
    }

    private static String insertVariant(Shape shape, String region, UUID uploadId,
                                        UUID transformationId, UUID assetId) {
        return "INSERT INTO " + shape.variant + " (" + shape.regionColumn
                + ", upload_id, named_transformation_id, asset_id) VALUES ('" + region + "', '"
                + uploadId + "', '" + transformationId + "', '" + assetId + "')";
    }

    private UUID insertAssetWithoutRegion(String node, Shape shape, String homeRegion)
            throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = cluster.connect(node, MEDIA_DB)) {
            execute(connection, "INSERT INTO " + shape.asset
                    + " (id, home_region) VALUES ('" + id + "', '" + homeRegion + "')");
        }
        return id;
    }

    private static String regionOf(Connection connection, Shape shape, UUID id) throws SQLException {
        return singleString(connection, "SELECT " + shape.regionColumn + " FROM " + shape.asset
                + " WHERE id = '" + id + "'");
    }

    private static long metadataCount(Connection connection, Shape shape, String region, UUID assetId)
            throws SQLException {
        return singleLong(connection, "SELECT count(*) FROM " + shape.metadata + " WHERE "
                + shape.regionColumn + " = '" + region + "' AND asset_id = '" + assetId + "'");
    }
}

