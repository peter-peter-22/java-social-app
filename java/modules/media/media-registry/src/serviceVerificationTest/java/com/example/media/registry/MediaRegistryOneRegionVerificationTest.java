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
import static com.example.media.registry.VerificationSql.column;
import static com.example.media.registry.VerificationSql.expectSqlState;
import static com.example.media.registry.VerificationSql.explainInsert;
import static com.example.media.registry.VerificationSql.showCreate;
import static com.example.media.registry.VerificationSql.uniquenessChecks;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Certificate suite for the single-node, one-region shape of the media registry on the pinned image
 * {@code cockroachdb/cockroach:v25.3.2}.
 *
 * <p>It certifies the development/single-region setup in this order:
 * <ol>
 *   <li>a {@code start-single-node} node with {@code --locality=region=test} (replication factor
 *       one) and a one-region multi-region database created with
 *       {@code ALTER DATABASE ... SET PRIMARY REGION 'test'};</li>
 *   <li>the real registry migrations, Hibernate {@code ddl-auto: validate} and repository CRUD on
 *       that one-region database;</li>
 *   <li>the visible custom {@code region} column RBR shape on the one-region database: row homing
 *       to {@code test}, every replica and leaseholder in {@code region=test}, and zero
 *       {@code EXPLAIN INSERT} uniqueness checks (with one region the upload primary key is local
 *       too, so the global check of the multi-region shape disappears).</li>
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
            execute(connection, "CREATE DATABASE " + MEDIA_DB);
            execute(connection, "ALTER DATABASE " + MEDIA_DB + " SET PRIMARY REGION '" + ONE_REGION + "'");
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
                        "spring.main.banner-mode=off",
                        "logging.level.root=WARN")
                .run();
    }

    @Test
    @Order(1)
    void singleNodeLocalityAndOneRegionDatabaseSetup() throws Exception {
        try (Connection connection = cluster.connect(NODE_ONE, "defaultdb")) {
            assertThat(singleString(connection, "SELECT version()"))
                    .startsWith("CockroachDB CCL v25.3.2");

            List<Map<String, String>> nodes = rows(connection,
                    "SELECT locality FROM crdb_internal.gossip_nodes");
            assertThat(nodes).hasSize(1);
            assertThat(nodes.getFirst().get("locality")).isEqualTo("region=" + ONE_REGION);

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

            probe("one_region_single_node",
                    "locality=region=test; SET PRIMARY REGION test; num_replicas=1");
        }
    }

    @Test
    @Order(2)
    void realMigrationsValidateAndRepositoriesWorkInOneRegion() throws Exception {
        try (ConfigurableApplicationContext context = bootRealRegistryContext()) {
            try (Connection connection = mediaDatabase()) {
                for (String table : List.of("stored_asset", "image_metadata", "video_metadata",
                        "upload", "variant", "named_transformations", "transformation_versions")) {
                    assertThat(showCreate(connection, table))
                            .as("SHOW CREATE TABLE %s", table)
                            .contains("LOCALITY REGIONAL BY TABLE IN PRIMARY REGION");
                }
                probe("real_migrations_one_region",
                        "applied; tables default to REGIONAL BY TABLE IN PRIMARY REGION");
            }
            RegistryCrudProbe.assertCrud(context, ONE_REGION);
            probe("real_registry_crud_one_region",
                    "transformation/asset/metadata/upload/variant CRUD ok");
        }
    }

    @Test
    @Order(3)
    void regionColumnRbrShapeWorksInOneRegion() throws Exception {
        try (Connection connection = mediaDatabase()) {
            RegionColumnSpikeSchema.createVisible(connection);
            String assetTable = RegionColumnSpikeSchema.VISIBLE_ASSET;
            String uploadTable = RegionColumnSpikeSchema.VISIBLE_UPLOAD;

            Map<String, String> regionColumn = column(connection, assetTable, "region");
            assertThat(regionColumn.get("is_hidden")).isEqualTo("f");
            assertThat(regionColumn.get("data_type")).contains("crdb_internal_region");
            assertThat(showCreate(connection, assetTable))
                    .contains("LOCALITY REGIONAL BY ROW AS region");

            UUID assetId = UUID.randomUUID();
            execute(connection, "INSERT INTO " + assetTable
                    + " (id, home_region) VALUES ('" + assetId + "', 'home-test')");
            assertThat(singleString(connection, "SELECT region FROM " + assetTable
                    + " WHERE id = '" + assetId + "'")).isEqualTo(ONE_REGION);

            List<Map<String, String>> ranges = rows(connection,
                    "SHOW RANGES FROM TABLE " + assetTable + " WITH DETAILS");
            assertThat(ranges).isNotEmpty();
            for (Map<String, String> range : ranges) {
                assertThat(range.get("replica_localities"))
                        .isEqualTo("{region=" + ONE_REGION + "}");
                assertThat(range.get("lease_holder_locality")).isEqualTo("region=" + ONE_REGION);
            }

            String uploadInsert = "INSERT INTO " + uploadTable + " (id, asset_id) VALUES ('"
                    + UUID.randomUUID() + "', '" + assetId + "')";
            List<String> assetPlan = explainInsert(connection,
                    "INSERT INTO " + assetTable + " (id, home_region) VALUES ('"
                            + UUID.randomUUID() + "', 'home-test')");
            List<String> uploadPlan = explainInsert(connection, uploadInsert);
            assertThat(uniquenessChecks(assetPlan)).as("asset insert: %s", assetPlan).isEmpty();
            // With one region every index is local, including the upload primary key: the global
            // uniqueness check of the multi-region shape does not appear.
            assertThat(uniquenessChecks(uploadPlan)).as("upload insert: %s", uploadPlan).isEmpty();

            expectSqlState(connection, "INSERT INTO " + assetTable
                    + " (id, home_region) VALUES ('" + assetId + "', 'home-test')",
                    "23505", "verify_asset_pkey");

            probe("one_region_rbr_shape",
                    "visible region column; homing region=test; single replica in region=test; "
                            + "EXPLAIN asset=0 upload=0 uniqueness checks (one region, all local)");
        }
    }

    private static String showCreateDatabase(Connection connection, String database)
            throws SQLException {
        return rows(connection, "SHOW CREATE DATABASE " + database)
                .getFirst().get("create_statement");
    }
}

