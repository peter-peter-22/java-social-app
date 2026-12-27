package com.example.media.registry;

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

import static com.example.media.registry.MediaRegistryVerificationCluster.NODE_ONE;
import static com.example.media.registry.MediaRegistryVerificationCluster.ONE_REGION;
import static com.example.media.registry.MediaRegistryVerificationCluster.execute;
import static com.example.media.registry.MediaRegistryVerificationCluster.probe;
import static com.example.media.registry.MediaRegistryVerificationCluster.rows;
import static com.example.media.registry.MediaRegistryVerificationCluster.singleString;
import static com.example.media.registry.RealSchemaSql.cleanupScan;
import static com.example.media.registry.RealSchemaSql.insertAsset;
import static com.example.media.registry.RealSchemaSql.insertAssetWithoutRegion;
import static com.example.media.registry.RealSchemaSql.insertImageMetadata;
import static com.example.media.registry.RealSchemaSql.insertUpload;
import static com.example.media.registry.RealSchemaSql.insertVariant;
import static com.example.media.registry.RealSchemaSql.planText;
import static com.example.media.registry.VerificationSql.explain;
import static com.example.media.registry.VerificationSql.explainInsert;
import static com.example.media.registry.VerificationSql.showCreate;
import static com.example.media.registry.VerificationSql.uniquenessChecks;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Certificate suite for the single-node, one-region media database on the pinned image
 * {@code cockroachdb/cockroach:v25.3.2}.
 *
 * <p>It certifies the development/single-region setup in this order:
 * <ol>
 *   <li>a {@code start-single-node} node with {@code --locality=region=test} (replication factor
 *       one);</li>
 *   <li>the real startup bootstrap configures the one-region multi-region database
 *       ({@code SET PRIMARY REGION 'test'}, {@code SURVIVE ZONE FAILURE}) before Liquibase; the
 *       real registry migrations apply (GLOBAL transformations, RBR media tables), Hibernate
 *       {@code ddl-auto: validate} passes and the real ports do CRUD;</li>
 *   <li>the real RBR schema on the one-region database: row homing to {@code test}, single
 *       replica and leaseholder in {@code region=test}, and zero {@code EXPLAIN INSERT}
 *       uniqueness checks on asset, metadata and variant inserts and on the upload primary key
 *       (with one region every index is local).</li>
 * </ol>
 *
 * <p>Run with {@code ./gradlew :media-registry:serviceVerificationTest}; the suite is not part of
 * {@code check}. Rules and measured results are recorded in {@code src/serviceVerificationTest/AGENTS.md}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MediaRegistryOneRegionVerificationTest {

    private static final String MEDIA_DB = "media_one_verify";

    private MediaRegistryVerificationCluster cluster;

    @BeforeAll
    void startSingleNodeAndCreateDatabase() {
        cluster = MediaRegistryVerificationCluster.startOneRegion();
        try (Connection connection = cluster.connect(NODE_ONE, "defaultdb")) {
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
        return cluster.connect(NODE_ONE, MEDIA_DB);
    }

    private ConfigurableApplicationContext bootRealRegistryContext() {
        return new SpringApplicationBuilder(VerificationApplication.class)
                .web(WebApplicationType.NONE)
                .logStartupInfo(false)
                .properties(
                        "spring.datasource.url=" + cluster.jdbcUrl(NODE_ONE, MEDIA_DB),
                        "spring.datasource.username=root",
                        "spring.datasource.password=",
                        "spring.datasource.hikari.connection-test-query=SELECT 1",
                        "spring.jpa.hibernate.ddl-auto=validate",
                        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.PostgreSQLDialect",
                        "spring.liquibase.change-log=classpath:db/db.changelog-master.yaml",
                        "spring.liquibase.enabled=true",
                        "media.region=" + ONE_REGION,
                        "media.database.primary-region=" + ONE_REGION,
                        "media.database.regions=" + ONE_REGION,
                        "spring.main.banner-mode=off",
                        "logging.level.root=WARN")
                .run();
    }

    @Test
    @Order(1)
    void singleNodeLocality() throws Exception {
        try (Connection connection = cluster.connect(NODE_ONE, "defaultdb")) {
            assertThat(singleString(connection, "SELECT version()"))
                    .startsWith("CockroachDB CCL v25.3.2");

            List<Map<String, String>> nodes = rows(connection,
                    "SELECT locality FROM crdb_internal.gossip_nodes");
            assertThat(nodes).hasSize(1);
            assertThat(nodes.getFirst().get("locality")).isEqualTo("region=" + ONE_REGION);

            probe("one_region_single_node", "locality=region=test");
        }
    }

    @Test
    @Order(2)
    void bootstrapConfiguresOneRegionAndRealMigrationsValidate() throws Exception {
        try (ConfigurableApplicationContext context = bootRealRegistryContext()) {
            try (Connection connection = mediaDatabase()) {
                List<Map<String, String>> regions = rows(connection,
                        "SHOW REGIONS FROM DATABASE " + MEDIA_DB);
                assertThat(regions).hasSize(1);
                assertThat(regions.getFirst())
                        .containsEntry("region", ONE_REGION)
                        .containsEntry("primary", "t");
                assertThat(showCreateDatabase(connection, MEDIA_DB))
                        .contains("PRIMARY REGION " + ONE_REGION + " REGIONS = " + ONE_REGION
                                + " SURVIVE ZONE FAILURE");
                String defaultZone = rows(connection, "SHOW ZONE CONFIGURATION FOR RANGE default")
                        .getFirst().get("raw_config_sql");
                assertThat(defaultZone).contains("num_replicas = 1");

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
                probe("one_region_bootstrap",
                        "SET PRIMARY REGION test + SURVIVE ZONE FAILURE before Liquibase; migrations "
                                + "and Hibernate validate applied; GLOBAL transformations, RBR media");
            }
            RegistryCrudProbe.assertCrud(context, ONE_REGION);
            probe("real_registry_crud_one_region",
                    "transformation/asset/metadata/upload/variant CRUD ok");
        }
    }

    @Test
    @Order(3)
    void realRbrSchemaHomingExplainChecksAndCleanupPlan() throws Exception {
        try (Connection connection = mediaDatabase()) {
            UUID homed = UUID.randomUUID();
            execute(connection, insertAssetWithoutRegion(homed, "home-test"));
            assertThat(singleString(connection, "SELECT region FROM stored_asset WHERE id = '" + homed + "'"))
                    .isEqualTo(ONE_REGION);

            List<Map<String, String>> ranges = rows(connection,
                    "SHOW RANGES FROM TABLE stored_asset WITH DETAILS");
            assertThat(ranges).isNotEmpty();
            for (Map<String, String> range : ranges) {
                assertThat(range.get("replica_localities"))
                        .isEqualTo("{region=" + ONE_REGION + "}");
                assertThat(range.get("lease_holder_locality")).isEqualTo("region=" + ONE_REGION);
            }

            UUID asset = UUID.randomUUID();
            UUID upload = UUID.randomUUID();
            UUID transformation = UUID.randomUUID();
            UUID version = UUID.randomUUID();
            UUID variantAsset = UUID.randomUUID();
            List<String> assetPlan = explainInsert(connection, insertAsset(ONE_REGION, asset));
            List<String> metadataPlan = explainInsert(connection, insertImageMetadata(ONE_REGION, asset));
            List<String> uploadPlan = explainInsert(connection, insertUpload(ONE_REGION, upload, asset));
            List<String> variantPlan = explainInsert(connection,
                    insertVariant(ONE_REGION, upload, transformation, version, variantAsset));
            assertThat(uniquenessChecks(assetPlan)).as("asset insert: %s", assetPlan).isEmpty();
            assertThat(uniquenessChecks(metadataPlan)).as("metadata insert: %s", metadataPlan).isEmpty();
            assertThat(uniquenessChecks(uploadPlan)).as("upload insert: %s", uploadPlan).isEmpty();
            assertThat(uniquenessChecks(variantPlan)).as("variant insert: %s", variantPlan).isEmpty();

            List<String> cleanupPlan = explain(connection, cleanupScan(ONE_REGION));
            String cleanupText = planText(cleanupPlan);
            assertThat(cleanupText)
                    .contains("stored_asset@stored_asset_status_created_at")
                    .contains("distribution: local")
                    .contains("'" + ONE_REGION + "'/'DELETED'");

            probe("one_region_real_rbr_schema",
                    "homing region=test; single replica in region=test; EXPLAIN asset=0 metadata=0 "
                            + "variant=0 upload=0 uniqueness checks; cleanup scans the local range");
        }
    }

    private static String showCreateDatabase(Connection connection, String database)
            throws SQLException {
        return rows(connection, "SHOW CREATE DATABASE " + database)
                .getFirst().get("create_statement");
    }
}
