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
import static com.example.media.registry.RealSchemaSql.cleanupScan;
import static com.example.media.registry.RealSchemaSql.insertAsset;
import static com.example.media.registry.RealSchemaSql.insertAssetWithoutRegion;
import static com.example.media.registry.RealSchemaSql.insertImageMetadata;
import static com.example.media.registry.RealSchemaSql.insertNamedTransformation;
import static com.example.media.registry.RealSchemaSql.insertTransformationVersion;
import static com.example.media.registry.RealSchemaSql.insertUpload;
import static com.example.media.registry.RealSchemaSql.insertVariant;
import static com.example.media.registry.RealSchemaSql.planText;
import static com.example.media.registry.VerificationSql.column;
import static com.example.media.registry.VerificationSql.columnNames;
import static com.example.media.registry.VerificationSql.expectSqlState;
import static com.example.media.registry.VerificationSql.explain;
import static com.example.media.registry.VerificationSql.explainInsert;
import static com.example.media.registry.VerificationSql.fkChecks;
import static com.example.media.registry.VerificationSql.selectedColumnLabels;
import static com.example.media.registry.VerificationSql.showCreate;
import static com.example.media.registry.VerificationSql.uniquenessChecks;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
            // The database starts without a region; the startup bootstrap configures it.
            execute(connection, "CREATE DATABASE " + MEDIA_DB);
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


    private ConfigurableApplicationContext bootRealRegistryContext(
            String node, String region, String primaryRegion, List<String> regions) {
        return new SpringApplicationBuilder(VerificationApplication.class)
                .web(WebApplicationType.NONE)
                .logStartupInfo(false)
                .properties(
                        "spring.datasource.url=" + cluster.jdbcUrl(node, MEDIA_DB),
                        "spring.datasource.username=root",
                        "spring.datasource.password=",
                        "spring.datasource.hikari.connection-test-query=SELECT 1",
                        "spring.jpa.hibernate.ddl-auto=validate",
                        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.PostgreSQLDialect",
                        "spring.liquibase.change-log=classpath:db/db.changelog-master.yaml",
                        "spring.liquibase.enabled=true",
                        "media.region=" + region,
                        "media.database.primary-region=" + primaryRegion,
                        "media.database.regions=" + String.join(",", regions),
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
    void bootstrapConfiguresThreeRegionsAndRealMigrationsValidate() throws Exception {
        try (ConfigurableApplicationContext context = bootRealRegistryContext(
                NODE_A, REGION_A, REGION_A, List.of(REGION_A, REGION_B, REGION_C))) {
            try (Connection connection = cluster.connect(NODE_A, "defaultdb")) {
                assertThat(singleString(connection, "SELECT version()"))
                        .startsWith("CockroachDB CCL v25.3.2");
                List<Map<String, String>> regions = rows(connection,
                        "SHOW REGIONS FROM DATABASE " + MEDIA_DB);
                assertThat(regions).hasSize(3);
                assertThat(regions).extracting(row -> row.get("region"))
                        .containsExactlyInAnyOrder(REGION_A, REGION_B, REGION_C);
                assertThat(regions.stream()
                        .filter(row -> "t".equals(row.get("primary")))
                        .findFirst().orElseThrow().get("region"))
                        .isEqualTo(REGION_A);
                assertThat(showCreateDatabase(connection, MEDIA_DB))
                        .contains("PRIMARY REGION \"" + REGION_A + "\"")
                        .contains("REGIONS = \"" + REGION_A + "\", \"" + REGION_B + "\", \""
                                + REGION_C + "\"")
                        .contains("SURVIVE ZONE FAILURE");
            }
            try (Connection connection = mediaDatabase()) {
                for (String table : List.of("named_transformations", "transformation_versions")) {
                    assertThat(showCreate(connection, table))
                            .as("SHOW CREATE TABLE %s", table)
                            .contains("LOCALITY GLOBAL");
                }
                for (String table : List.of("stored_asset", "image_metadata", "video_metadata",
                        "upload", "variant")) {
                    assertThat(showCreate(connection, table))
                            .as("SHOW CREATE TABLE %s", table)
                            .contains("LOCALITY REGIONAL BY ROW AS region");
                }
                String assetTable = showCreate(connection, "stored_asset");
                assertThat(assetTable)
                        .contains("PRIMARY KEY (region ASC, id ASC)")
                        .contains("stored_asset_status_created_at")
                        .contains("(region ASC, status ASC, created_at ASC)");
                assertThat(showCreate(connection, "image_metadata"))
                        .contains("PRIMARY KEY (region ASC, asset_id ASC)")
                        .contains("FOREIGN KEY (region, asset_id) REFERENCES public.stored_asset(region, id) ON DELETE CASCADE");
                assertThat(showCreate(connection, "video_metadata"))
                        .contains("PRIMARY KEY (region ASC, asset_id ASC)");
                assertThat(showCreate(connection, "upload"))
                        .contains("PRIMARY KEY (id ASC)")
                        .contains("UNIQUE INDEX upload_region_asset_id_key (region ASC, asset_id ASC)")
                        .contains("UNIQUE INDEX upload_region_id_key (region ASC, id ASC)")
                        .contains("FOREIGN KEY (region, asset_id) REFERENCES public.stored_asset(region, id)");
                assertThat(showCreate(connection, "variant"))
                        .contains("PRIMARY KEY (region ASC, upload_id ASC, named_transformation_id ASC)")
                        .contains("UNIQUE INDEX variant_region_asset_id_key (region ASC, asset_id ASC)")
                        .contains("FOREIGN KEY (region, upload_id) REFERENCES public.upload(region, id)")
                        .contains("FOREIGN KEY (region, asset_id) REFERENCES public.stored_asset(region, id)");
                probe("real_migrations_three_region",
                        "bootstrap applied regions a,b,c primary a SURVIVE ZONE FAILURE; "
                                + "GLOBAL transformations; RBR media tables with composite local keys");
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
            UUID viaB = spikeInsertAssetWithoutRegion(NODE_B, shape, "home-b");
            assertThat(regionOf(connection, shape, viaB)).isEqualTo(REGION_B);
            UUID viaC = spikeInsertAssetWithoutRegion(NODE_C, shape, "home-c");
            assertThat(regionOf(connection, shape, viaC)).isEqualTo(REGION_C);
            // An explicit region wins over the gateway.
            UUID explicit = UUID.randomUUID();
            execute(connection, spikeInsertAsset(shape, REGION_C, explicit));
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

            UUID viaB = spikeInsertAssetWithoutRegion(NODE_B, shape, "home-b");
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

        List<String> assetPlan = explainInsert(connection, spikeInsertAsset(shape, REGION_A, asset));
        List<String> metadataPlan = explainInsert(connection, spikeInsertMetadata(shape, REGION_A, asset));
        List<String> uploadPlan = explainInsert(connection, spikeInsertUpload(shape, REGION_A, upload, asset));
        List<String> variantPlan = explainInsert(connection,
                spikeInsertVariant(shape, REGION_A, upload, transformation, variantAsset));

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
        execute(connection, spikeInsertAsset(shape, REGION_A, assetId));

        expectSqlState(connection, spikeInsertAsset(shape, REGION_A, assetId), "23505", shape.assetKey);

        // The same asset id homed in another region is a different asset.
        execute(connection, spikeInsertAsset(shape, REGION_B, assetId));
        assertThat(singleLong(connection, "SELECT count(*) FROM " + shape.asset
                + " WHERE id = '" + assetId + "'")).isEqualTo(2);
        assertThat(singleLong(connection, "SELECT count(*) FROM " + shape.asset + " WHERE "
                + shape.regionColumn + " = '" + REGION_A + "' AND id = '" + assetId + "'")).isEqualTo(1);

        // The upload primary key is the single global unique check.
        UUID uploadId = UUID.randomUUID();
        execute(connection, spikeInsertUpload(shape, REGION_A, uploadId, assetId));
        UUID assetInB = UUID.randomUUID();
        execute(connection, spikeInsertAsset(shape, REGION_B, assetInB));
        expectSqlState(connection, spikeInsertUpload(shape, REGION_B, uploadId, assetInB),
                "23505", shape.uploadKey);
        assertThat(singleLong(connection, "SELECT count(*) FROM " + shape.upload
                + " WHERE id = '" + uploadId + "'")).isEqualTo(1);

        // The local upload (region, asset_id) unique rejects a second upload of the same local asset.
        UUID secondUpload = UUID.randomUUID();
        expectSqlState(connection, spikeInsertUpload(shape, REGION_A, secondUpload, assetId),
                "23505", "asset_id_key");

        // ON DELETE CASCADE on the metadata row.
        UUID cascadingAsset = UUID.randomUUID();
        execute(connection, spikeInsertAsset(shape, REGION_A, cascadingAsset));
        execute(connection, spikeInsertMetadata(shape, REGION_A, cascadingAsset));
        assertThat(metadataCount(connection, shape, REGION_A, cascadingAsset)).isEqualTo(1);
        execute(connection, "DELETE FROM " + shape.asset + " WHERE " + shape.regionColumn
                + " = '" + REGION_A + "' AND id = '" + cascadingAsset + "'");
        assertThat(metadataCount(connection, shape, REGION_A, cascadingAsset)).isZero();

        // A composite foreign key rejects a reference across regions.
        UUID regionOnlyAsset = UUID.randomUUID();
        execute(connection, spikeInsertAsset(shape, REGION_A, regionOnlyAsset));
        expectSqlState(connection, spikeInsertMetadata(shape, REGION_B, regionOnlyAsset), "23503", null);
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

    @Test
    @Order(7)
    void realSchemaHomingExplainChecksDuplicatesForeignKeysAndQueryPlans() throws Exception {
        try (Connection connection = mediaDatabase()) {
            // Row homing by gateway on the real RBR table: the node's region is the default.
            UUID assetViaB = insertAssetWithoutRegionOn(NODE_B, "home-b");
            assertThat(regionOfAsset(connection, assetViaB)).isEqualTo(REGION_B);
            UUID assetViaC = insertAssetWithoutRegionOn(NODE_C, "home-c");
            assertThat(regionOfAsset(connection, assetViaC)).isEqualTo(REGION_C);

            UUID transformationId = UUID.randomUUID();
            UUID versionId = UUID.randomUUID();
            execute(connection, insertNamedTransformation(
                    transformationId, "verify-real-" + UUID.randomUUID()));
            execute(connection, insertTransformationVersion(versionId, transformationId));
            UUID assetA = UUID.randomUUID();
            execute(connection, insertAsset(REGION_A, assetA));
            execute(connection, insertImageMetadata(REGION_A, assetA));
            UUID uploadA = UUID.randomUUID();
            execute(connection, insertUpload(REGION_A, uploadA, assetA));
            UUID variantAsset = UUID.randomUUID();
            execute(connection, insertAsset(REGION_A, variantAsset));
            execute(connection, insertVariant(
                    REGION_A, uploadA, transformationId, versionId, variantAsset));

            UUID plannedAsset = UUID.randomUUID();
            UUID plannedUpload = UUID.randomUUID();
            List<String> assetPlan = explainInsert(connection, insertAsset(REGION_A, plannedAsset));
            List<String> metadataPlan = explainInsert(connection,
                    insertImageMetadata(REGION_A, plannedAsset));
            List<String> uploadPlan = explainInsert(connection,
                    insertUpload(REGION_A, plannedUpload, plannedAsset));
            List<String> variantPlan = explainInsert(connection, insertVariant(
                    REGION_A, plannedUpload, transformationId, versionId, UUID.randomUUID()));
            assertThat(uniquenessChecks(assetPlan)).as("asset insert: %s", assetPlan).isEmpty();
            assertThat(uniquenessChecks(metadataPlan)).as("metadata insert: %s", metadataPlan).isEmpty();
            assertThat(uniquenessChecks(variantPlan)).as("variant insert: %s", variantPlan).isEmpty();
            assertThat(uniquenessChecks(uploadPlan))
                    .as("upload insert: %s", uploadPlan)
                    .containsExactly("uniqueness check: upload@upload_pkey");
            assertThat(fkChecks(metadataPlan)).contains("FK check: stored_asset@stored_asset_pkey");
            assertThat(fkChecks(uploadPlan)).contains("FK check: stored_asset@stored_asset_pkey");
            assertThat(fkChecks(variantPlan)).contains(
                    "FK check: upload@upload_region_id_key",
                    "FK check: stored_asset@stored_asset_pkey");

            // Duplicate and FK behavior on the real schema.
            expectSqlState(connection, insertAsset(REGION_A, assetA), "23505", "stored_asset_pkey");
            execute(connection, insertAsset(REGION_B, assetA));
            assertThat(singleLong(connection,
                    "SELECT count(*) FROM stored_asset WHERE id = '" + assetA + "'")).isEqualTo(2);
            UUID assetInB = UUID.randomUUID();
            execute(connection, insertAsset(REGION_B, assetInB));
            expectSqlState(connection, insertUpload(REGION_B, uploadA, assetInB), "23505", "upload_pkey");
            UUID secondUpload = UUID.randomUUID();
            expectSqlState(connection, insertUpload(REGION_A, secondUpload, assetA), "23505", "asset_id_key");

            UUID cascadingAsset = UUID.randomUUID();
            execute(connection, insertAsset(REGION_A, cascadingAsset));
            execute(connection, insertImageMetadata(REGION_A, cascadingAsset));
            assertThat(metadataCount(connection, REGION_A, cascadingAsset)).isEqualTo(1);
            execute(connection, "DELETE FROM stored_asset WHERE region = '" + REGION_A
                    + "' AND id = '" + cascadingAsset + "'");
            assertThat(metadataCount(connection, REGION_A, cascadingAsset)).isZero();
            UUID regionOnlyAsset = UUID.randomUUID();
            execute(connection, insertAsset(REGION_A, regionOnlyAsset));
            expectSqlState(connection, insertImageMetadata(REGION_B, regionOnlyAsset), "23503", null);
            expectSqlState(connection, "DELETE FROM stored_asset WHERE region = '" + REGION_A
                    + "' AND id = '" + assetA + "'", "23503", null);
            UUID variantAssetInB = UUID.randomUUID();
            execute(connection, insertAsset(REGION_B, variantAssetInB));
            expectSqlState(connection, insertVariant(
                    REGION_B, uploadA, transformationId, versionId, variantAssetInB), "23503", null);

            // Child lookups carry the region and seek the local partition; cleanup scans the local
            // status range through the region-prefixed index.
            String assetLookup = planText(explain(connection,
                    "SELECT * FROM stored_asset WHERE region = '" + REGION_A
                            + "' AND id = '" + assetA + "'"));
            assertThat(assetLookup).contains("stored_asset@stored_asset_pkey")
                    .contains("distribution: local").contains("'" + REGION_A + "'");
            String metadataLookup = planText(explain(connection,
                    "SELECT * FROM image_metadata WHERE region = '" + REGION_A
                            + "' AND asset_id = '" + assetA + "'"));
            assertThat(metadataLookup).contains("image_metadata@image_metadata_pkey")
                    .contains("distribution: local").contains("'" + REGION_A + "'");
            String variantLookup = planText(explain(connection,
                    "SELECT * FROM variant WHERE region = '" + REGION_A
                            + "' AND upload_id = '" + uploadA
                            + "' AND named_transformation_id = '" + transformationId + "'"));
            assertThat(variantLookup).contains("variant@variant_pkey")
                    .contains("distribution: local").contains("'" + REGION_A + "'");
            String cleanupPlan = planText(explain(connection, cleanupScan(REGION_A)));
            assertThat(cleanupPlan).contains("stored_asset@stored_asset_status_created_at")
                    .contains("distribution: local")
                    .contains("'" + REGION_A + "'/'DELETED'");

            String database = showCreateDatabase(connection, MEDIA_DB);
            assertThat(database).contains("SURVIVE ZONE FAILURE");
            String databaseZone = rows(connection, "SHOW ZONE CONFIGURATION FOR DATABASE " + MEDIA_DB)
                    .getFirst().get("raw_config_sql").replace("\n", " ");
            assertThat(databaseZone)
                    .contains("+region=" + REGION_A + ": 1")
                    .contains("+region=" + REGION_B + ": 1")
                    .contains("+region=" + REGION_C + ": 1");
            probe("real_schema_zone_survival",
                    "database survival=SURVIVE ZONE FAILURE; zone=" + databaseZone);
            probe("real_schema_explain_keys_plans",
                    "EXPLAIN insert asset=0 metadata=0 variant=0 upload=1 (upload_pkey); "
                            + "local region lookups and cleanup index scan");
        }
    }

    @Test
    @Order(8)
    void gatewayRegionAssertionAndOtherRegionStartup() throws Exception {
        try (ConfigurableApplicationContext context = bootRealRegistryContext(
                NODE_B, REGION_B, REGION_A, List.of(REGION_A, REGION_B, REGION_C))) {
            probe("other_region_startup", "region-b context started idempotently against the shared database");
        }
        assertThatThrownBy(() -> bootRealRegistryContext(
                NODE_B, REGION_A, REGION_A, List.of(REGION_A, REGION_B, REGION_C)).close())
                .satisfies(error -> assertThat(causeMessages(error)).contains("gateway_region"));
        assertThatThrownBy(() -> bootRealRegistryContext(
                NODE_A, REGION_A, REGION_B, List.of(REGION_A, REGION_B, REGION_C)).close())
                .satisfies(error -> assertThat(causeMessages(error)).contains("primary region"));
        probe("gateway_region_assertion",
                "mismatched media.region and non-primary region configuration are rejected at startup");
    }

    private UUID insertAssetWithoutRegionOn(String node, String homeRegion) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = cluster.connect(node, MEDIA_DB)) {
            execute(connection, insertAssetWithoutRegion(id, homeRegion));
        }
        return id;
    }

    private static String regionOfAsset(Connection connection, UUID id) throws SQLException {
        return singleString(connection,
                "SELECT region FROM stored_asset WHERE id = '" + id + "'");
    }

    private static long metadataCount(Connection connection, String region, UUID assetId)
            throws SQLException {
        return singleLong(connection,
                "SELECT count(*) FROM image_metadata WHERE region = '" + region
                        + "' AND asset_id = '" + assetId + "'");
    }

    private static String showCreateDatabase(Connection connection, String database)
            throws SQLException {
        return rows(connection, "SHOW CREATE DATABASE " + database)
                .getFirst().get("create_statement");
    }

    private static String causeMessages(Throwable error) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = error; cause != null; cause = cause.getCause())
            messages.append(cause.getMessage()).append(" | ");
        return messages.toString();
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


    private static String spikeInsertAsset(Shape shape, String region, UUID id) {
        return "INSERT INTO " + shape.asset + " (" + shape.regionColumn
                + ", id, home_region) VALUES ('" + region + "', '" + id + "', 'home-" + region + "')";
    }

    private static String spikeInsertMetadata(Shape shape, String region, UUID assetId) {
        return "INSERT INTO " + shape.metadata + " (" + shape.regionColumn
                + ", asset_id, resolution_x, resolution_y) VALUES ('" + region + "', '"
                + assetId + "', 10, 20)";
    }

    private static String spikeInsertUpload(Shape shape, String region, UUID uploadId, UUID assetId) {
        return "INSERT INTO " + shape.upload + " (id, " + shape.regionColumn
                + ", asset_id) VALUES ('" + uploadId + "', '" + region + "', '" + assetId + "')";
    }

    private static String spikeInsertVariant(Shape shape, String region, UUID uploadId,
                                        UUID transformationId, UUID assetId) {
        return "INSERT INTO " + shape.variant + " (" + shape.regionColumn
                + ", upload_id, named_transformation_id, asset_id) VALUES ('" + region + "', '"
                + uploadId + "', '" + transformationId + "', '" + assetId + "')";
    }

    private UUID spikeInsertAssetWithoutRegion(String node, Shape shape, String homeRegion)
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

