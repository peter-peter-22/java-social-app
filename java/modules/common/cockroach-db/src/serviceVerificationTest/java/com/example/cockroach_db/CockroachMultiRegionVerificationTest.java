package com.example.cockroach_db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static com.example.cockroach_db.ClusterTopologyAssertions.assertContainedIn;
import static com.example.cockroach_db.ClusterTopologyAssertions.assertLeaseHoldersIn;
import static com.example.cockroach_db.ClusterTopologyAssertions.assertLiveReplicasOnly;
import static com.example.cockroach_db.ClusterTopologyAssertions.assertNoLearners;
import static com.example.cockroach_db.ClusterTopologyAssertions.assertRegionLossSurvivable;
import static com.example.cockroach_db.ClusterTopologyAssertions.assertRegionsCovered;
import static com.example.cockroach_db.ClusterTopologyAssertions.assertVoterCount;
import static com.example.cockroach_db.ClusterTopologyAssertions.assertVoterDistribution;
import static com.example.cockroach_db.ClusterTopologyAssertions.ranges;
import static com.example.cockroach_db.CockroachVerificationCluster.NODE_A1;
import static com.example.cockroach_db.CockroachVerificationCluster.NODE_A2;
import static com.example.cockroach_db.CockroachVerificationCluster.NODE_A3;
import static com.example.cockroach_db.CockroachVerificationCluster.NODE_B1;
import static com.example.cockroach_db.CockroachVerificationCluster.NODE_B2;
import static com.example.cockroach_db.CockroachVerificationCluster.NODE_C1;
import static com.example.cockroach_db.CockroachVerificationCluster.REGION_A;
import static com.example.cockroach_db.CockroachVerificationCluster.REGION_B;
import static com.example.cockroach_db.CockroachVerificationCluster.REGION_C;
import static com.example.cockroach_db.CockroachVerificationCluster.await;
import static com.example.cockroach_db.CockroachVerificationCluster.count;
import static com.example.cockroach_db.CockroachVerificationCluster.execute;
import static com.example.cockroach_db.CockroachVerificationCluster.rows;
import static com.example.cockroach_db.CockroachVerificationCluster.singleString;
import static com.example.cockroach_db.CockroachVerificationCluster.sleep;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Certificate suite for CockroachDB multi-region mechanics on the pinned image
 * {@code cockroachdb/cockroach:v25.3.2}.
 *
 * <p>It is an infrastructure compatibility test, not an application test: the tables are synthetic
 * shapes (a GLOBAL account, a REGIONAL BY ROW post, a single-region session) and never the real
 * social schema. It certifies, in this order:
 *
 * <ol>
 *   <li>cluster and database declarations: three regions, both survival goals, replica factor;</li>
 *   <li>the GLOBAL shape: all-region replicas and cross-region unique rejection;</li>
 *   <li>the REGIONAL BY ROW shape: gateway-region row homing, FK to a global parent, self-FK,
 *       a globally enforced implicit unique index, five voters and the region-loss quorum;</li>
 *   <li>zone failure: the region-pinned table survives one zone, is unavailable after a second zone
 *       in the same region, then recovers;</li>
 *   <li>two-node region failure: rows homed in the dead region stay writable, global writes work,
 *       leaseholders stay in live regions, recovery;</li>
 *   <li>whole primary-region loss: the pinned table is down as designed while region-surviving data
 *       keeps working, then everything recovers;</li>
 *   <li>recovery sweep: topology, learners, failed jobs and the durability of every probe row;</li>
 *   <li>capability probes: secondary region, super region, placement-restricted guard and
 *       cross-database foreign keys on this image.</li>
 * </ol>
 *
 * <p>Scenarios are ordered because the outage steps change cluster-wide availability on purpose. A
 * failure makes later scenarios less meaningful, but each still reports its own evidence. Every
 * wait is a bounded poll on an observable, and a "must be unavailable" assertion needs a settle
 * window (a leaseholder keeps serving lease-based reads until its lease expires) followed by
 * sustained, statement-timeout-bounded failures, so a slow machine cannot turn it into a pass.
 *
 * <p>Results recorded on v25.3.2 (three consecutive green runs, two to four minutes each):
 * {@code PLACEMENT RESTRICTED} works for the pinned table; a globally unique insert on a
 * REGIONAL BY ROW table still succeeds while one region is unreachable; adding {@code crdb_region}
 * to a unique index is rejected with {@code 0A000}; super regions work; secondary regions are
 * accepted only without REGIONAL BY ROW tables; cross-database FKs are rejected with {@code 42830}
 * unless {@code sql.cross_db_fks.enabled} is set.
 *
 * <p>Run with {@code ./gradlew :cockroach-db:serviceVerificationTest}; the suite is not part of
 * {@code check}. Docker needs about 4 GiB of headroom. The rules of this source set are recorded in
 * {@code src/serviceVerificationTest/AGENTS.md}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CockroachMultiRegionVerificationTest {

    private static final String REGION_DB = "verify_region";
    private static final String ZONE_DB = "verify_zone";
    private static final String PROBE_DB = "verify_probe";
    private static final String PROBE_SUPER_DB = "verify_probe_super";

    private static final List<String> REGIONS = List.of(REGION_A, REGION_B, REGION_C);
    private static final List<String> SURVIVING_AFTER_B_LOSS = List.of(REGION_A, REGION_C);

    // Phase-specific budgets. Startup and rebalancing are polled on an observable, never slept
    // through; the unavailability window applies only after the lease settle window.
    private static final Duration REBALANCE = Duration.ofSeconds(180);
    private static final Duration AVAILABILITY = Duration.ofSeconds(90);
    private static final Duration RECOVERY = Duration.ofSeconds(240);
    private static final Duration UNAVAILABILITY_SETTLE = Duration.ofSeconds(25);
    private static final Duration UNAVAILABILITY_WINDOW = Duration.ofSeconds(30);
    private static final String STATEMENT_TIMEOUT = "5s";
    private static final String FEATURE_NOT_SUPPORTED = "0A000";

    private CockroachVerificationCluster cluster;
    private String sessionPinning = "unknown";

    private final List<UUID> insertedAccounts = new ArrayList<>();
    private final List<UUID> insertedPosts = new ArrayList<>();
    private UUID baselineAuthor;
    private String baselineAuthorEmail;
    private String baselineAuthorHandle;
    private String sessionToken;
    private UniquePostAttempt outageUniquePost;

    @BeforeAll
    void startCluster() {
        cluster = CockroachVerificationCluster.start();
        try {
            createRegionDatabase();
            createZoneDatabase();
            createProbeDatabases();
            awaitInitialTopology();
            baselineAuthorEmail = uniqueEmail();
            baselineAuthorHandle = uniqueHandle();
            baselineAuthor = insertGlobal(NODE_A1, baselineAuthorEmail, baselineAuthorHandle);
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

    private void createRegionDatabase() throws SQLException {
        try (Connection connection = cluster.connect(NODE_A1, "defaultdb")) {
            execute(connection, "CREATE DATABASE " + REGION_DB);
            execute(connection, "ALTER DATABASE " + REGION_DB + " SET PRIMARY REGION '" + REGION_A + "'");
            execute(connection, "ALTER DATABASE " + REGION_DB + " ADD REGION '" + REGION_B + "'");
            execute(connection, "ALTER DATABASE " + REGION_DB + " ADD REGION '" + REGION_C + "'");
            execute(connection, "ALTER DATABASE " + REGION_DB + " SURVIVE REGION FAILURE");
        }
        try (Connection connection = cluster.connect(NODE_A1, REGION_DB)) {
            execute(connection, """
                    CREATE TABLE global_account (
                      id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                      email varchar(320) NOT NULL UNIQUE,
                      handle varchar(40) NOT NULL UNIQUE,
                      created_at timestamptz NOT NULL DEFAULT now()
                    ) LOCALITY GLOBAL
                    """);
            execute(connection, """
                    CREATE TABLE row_post (
                      id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                      author_id uuid NOT NULL REFERENCES global_account (id),
                      reply_to_id uuid REFERENCES row_post (id),
                      body varchar(500),
                      unique_probe varchar(64) NOT NULL,
                      created_at timestamptz NOT NULL DEFAULT now()
                    )
                    """);
            execute(connection, "ALTER TABLE row_post SET LOCALITY REGIONAL BY ROW");
            execute(connection, "CREATE UNIQUE INDEX row_post_unique_probe ON row_post (unique_probe)");
        }
    }

    private void createZoneDatabase() throws SQLException {
        try (Connection connection = cluster.connect(NODE_A1, "defaultdb")) {
            execute(connection, "CREATE DATABASE " + ZONE_DB);
            execute(connection, "ALTER DATABASE " + ZONE_DB + " SET PRIMARY REGION '" + REGION_A + "'");
            execute(connection, "ALTER DATABASE " + ZONE_DB + " ADD REGION '" + REGION_B + "'");
            execute(connection, "ALTER DATABASE " + ZONE_DB + " ADD REGION '" + REGION_C + "'");
            execute(connection, "ALTER DATABASE " + ZONE_DB + " SURVIVE ZONE FAILURE");
        }
        try (Connection connection = cluster.connect(NODE_A1, ZONE_DB)) {
            execute(connection, """
                    CREATE TABLE zone_session (
                      id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
                      user_id uuid NOT NULL,
                      token_hash varchar(64) NOT NULL UNIQUE,
                      expires_at timestamptz NOT NULL
                    ) LOCALITY REGIONAL BY TABLE IN 'region-a'
                    """);
        }
        pinSessionTable();
    }

    private void pinSessionTable() throws SQLException {
        try (Connection connection = cluster.connect(NODE_A1, ZONE_DB)) {
            boolean sessionSettingAvailable = true;
            try {
                execute(connection, "SET enable_multiregion_placement_policy = 'on'");
            } catch (SQLException e) {
                sessionSettingAvailable = false;
                probe("placement_policy_session_setting", "unavailable: " + e.getMessage());
            }
            try {
                execute(connection, "ALTER DATABASE " + ZONE_DB + " PLACEMENT RESTRICTED");
                sessionPinning = "placement-restricted";
                probe("placement_policy_session_setting_required", String.valueOf(sessionSettingAvailable));
            } catch (SQLException e) {
                probe("placement_restricted", "unsupported: " + e.getSQLState() + " " + e.getMessage());
                try {
                    execute(connection, "ALTER TABLE zone_session CONFIGURE ZONE USING num_replicas = 3, num_voters = 3, "
                            + "constraints = '{\"+region=" + REGION_A + "\": 3}', "
                            + "voter_constraints = '{\"+region=" + REGION_A + "\": 3}', "
                            + "lease_preferences = '[[+region=" + REGION_A + "]]'");
                    sessionPinning = "table-zone-config";
                } catch (SQLException fallback) {
                    throw new IllegalStateException(
                            "cannot pin zone_session to " + REGION_A + ": " + fallback.getMessage(), fallback);
                }
            }
            probe("session_table_pinning", sessionPinning);
        }
    }

    private void createProbeDatabases() throws SQLException {
        try (Connection connection = cluster.connect(NODE_A1, "defaultdb")) {
            createMultiRegionDatabase(connection, PROBE_DB, "REGION FAILURE");
            execute(connection, "ALTER DATABASE " + PROBE_DB + " SET SECONDARY REGION '" + REGION_C + "'");
            createMultiRegionDatabase(connection, PROBE_SUPER_DB, "ZONE FAILURE");
        }
        for (String database : List.of(PROBE_DB, PROBE_SUPER_DB)) {
            try (Connection connection = cluster.connect(NODE_A1, database)) {
                execute(connection, "CREATE TABLE probe_regional (id uuid PRIMARY KEY, body varchar(100)) "
                        + "LOCALITY REGIONAL BY TABLE IN '" + REGION_A + "'");
            }
        }
    }

    private void createMultiRegionDatabase(Connection connection, String database, String survivalGoal)
            throws SQLException {
        execute(connection, "CREATE DATABASE " + database);
        execute(connection, "ALTER DATABASE " + database + " SET PRIMARY REGION '" + REGION_A + "'");
        execute(connection, "ALTER DATABASE " + database + " ADD REGION '" + REGION_B + "'");
        execute(connection, "ALTER DATABASE " + database + " ADD REGION '" + REGION_C + "'");
        execute(connection, "ALTER DATABASE " + database + " SURVIVE " + survivalGoal);
    }

    private void awaitInitialTopology() {
        awaitRanges(REGION_DB, "global_account", REBALANCE, ranges -> {
            assertNoLearners(ranges);
            assertRegionsCovered(ranges, REGIONS);
        });
        awaitRanges(ZONE_DB, "zone_session", REBALANCE, ranges -> {
            assertVoterCount(ranges, 3);
            assertContainedIn(ranges, REGION_A);
        });
    }

    /**
     * Topology and declarations: three cluster regions with the expected zones, the pinned server
     * version, {@code verify_region} surviving a region failure with five replicas, and
     * {@code verify_zone} on the default zone goal.
     */
    @Test
    @Order(1)
    void clusterAndDatabaseDeclarations() throws SQLException {
        try (Connection connection = cluster.connect(NODE_A1, "defaultdb")) {
            assertThat(singleString(connection, "SELECT version()")).contains("v25.3.2");

            List<Map<String, String>> clusterRegions = rows(connection, "SHOW REGIONS FROM CLUSTER");
            assertThat(clusterRegions).extracting(row -> row.get("region"))
                    .contains(REGION_A, REGION_B, REGION_C);
            Map<String, String> regionARow = rowOf(clusterRegions, "region", REGION_A);
            assertThat(regionARow.get("zones")).contains("a1", "a2", "a3");

            List<Map<String, String>> databases = rows(connection, "SHOW DATABASES");
            Map<String, String> regionDatabase = rowOf(databases, "database_name", REGION_DB);
            assertThat(regionDatabase.get("primary_region")).isEqualTo(REGION_A);
            assertThat(regionDatabase.get("survival_goal")).isEqualTo("region");
            assertThat(regionDatabase.get("regions")).contains(REGION_A, REGION_B, REGION_C);

            Map<String, String> zoneDatabase = rowOf(databases, "database_name", ZONE_DB);
            assertThat(zoneDatabase.get("survival_goal")).isEqualTo("zone");

            assertThat(zoneConfigSql(connection, "DATABASE " + REGION_DB)).contains("num_replicas = 5");
        }
    }

    /**
     * The email/handle shape: a GLOBAL row is readable through every region, duplicate email and
     * duplicate handle are rejected with {@code 23505} from another region, and the replicas cover
     * all regions. Replica counts are deliberately not pinned for GLOBAL tables.
     */
    @Test
    @Order(2)
    void globalAccountIsReadableEverywhereAndGloballyUnique() throws SQLException {
        String email = uniqueEmail();
        String handle = uniqueHandle();
        insertGlobal(NODE_A1, email, handle);

        for (String node : List.of(NODE_A1, NODE_A2, NODE_B1, NODE_C1)) {
            try (Connection connection = cluster.connect(node, REGION_DB)) {
                assertThat(singleString(connection,
                        "SELECT handle FROM global_account WHERE email = '" + email + "'"))
                        .as("read of a GLOBAL row through %s", node)
                        .isEqualTo(handle);
            }
        }

        assertSqlState(NODE_C1, REGION_DB,
                "INSERT INTO global_account (email, handle) VALUES ('"
                        + email + "', '" + uniqueHandle() + "')",
                SQLErrorCodes.UNIQUE_VIOLATION);
        assertSqlState(NODE_C1, REGION_DB,
                "INSERT INTO global_account (email, handle) VALUES ('"
                        + uniqueEmail() + "', '" + handle + "')",
                SQLErrorCodes.UNIQUE_VIOLATION);

        awaitRanges(REGION_DB, "global_account", REBALANCE, ranges -> {
            assertNoLearners(ranges);
            assertRegionsCovered(ranges, REGIONS);
        });
    }

    /**
     * The post shape: rows home in the gateway region, a reply references a row homed elsewhere,
     * orphan parents are rejected with {@code 23503}, the implicitly partitioned unique index is
     * globally enforced ({@code 23505}), adding {@code crdb_region} to a unique index is rejected
     * with {@code 0A000}, and every range keeps five voters in a {@code 2+2+1} distribution that
     * survives any single region loss.
     */
    @Test
    @Order(3)
    void regionalRowsAreHomedInTheGatewayRegionAndKeepReferentialIntegrity() throws SQLException {
        UUID postId = UUID.randomUUID();
        String sharedProbe = uniqueProbe();
        try (Connection connection = cluster.connect(NODE_B1, REGION_DB)) {
            execute(connection, postInsert(postId, baselineAuthor, null, "from region-b", sharedProbe));
            assertThat(singleString(connection, "SELECT crdb_region FROM row_post WHERE id = '" + postId + "'"))
                    .as("a row written through crdb-b1 is homed in region-b")
                    .isEqualTo(REGION_B);
        }
        insertedPosts.add(postId);

        for (String node : List.of(NODE_A2, NODE_C1)) {
            try (Connection connection = cluster.connect(node, REGION_DB)) {
                assertThat(singleString(connection,
                        "SELECT body FROM row_post WHERE id = '" + postId + "'"))
                        .as("read of a region-b row through %s", node)
                        .isEqualTo("from region-b");
            }
        }

        UUID replyId = UUID.randomUUID();
        try (Connection connection = cluster.connect(NODE_C1, REGION_DB)) {
            execute(connection, postInsert(replyId, baselineAuthor, postId, "reply from region-c",
                    uniqueProbe()));
            assertThat(singleString(connection, "SELECT crdb_region FROM row_post WHERE id = '" + replyId + "'"))
                    .as("a reply written through crdb-c1 is homed in region-c")
                    .isEqualTo(REGION_C);
        }
        insertedPosts.add(replyId);

        assertSqlState(NODE_A2, REGION_DB,
                postInsert(UUID.randomUUID(), UUID.randomUUID(), null, "orphan author", uniqueProbe()),
                SQLErrorCodes.FOREIGN_KEY_VIOLATION);
        assertSqlState(NODE_A2, REGION_DB,
                postInsert(UUID.randomUUID(), baselineAuthor, UUID.randomUUID(), "orphan parent", uniqueProbe()),
                SQLErrorCodes.FOREIGN_KEY_VIOLATION);

        // Implicitly partitioned unique index: a duplicate from another region is rejected.
        assertSqlState(NODE_C1, REGION_DB,
                postInsert(UUID.randomUUID(), baselineAuthor, null, "duplicate probe", sharedProbe),
                SQLErrorCodes.UNIQUE_VIOLATION);

        // v25.3 finding: the region column cannot be added to a unique index of a REGIONAL BY ROW
        // table, so every unique index on such a table is globally enforced (no per-region variant).
        try (Connection connection = cluster.connect(NODE_A1, REGION_DB)) {
            try {
                execute(connection, "CREATE UNIQUE INDEX row_post_explicit_region ON row_post (crdb_region, body)");
                throw new AssertionError("a unique index explicitly partitioned on crdb_region was accepted");
            } catch (SQLException e) {
                assertThat(e.getSQLState())
                        .as("explicitly partitioned unique index on an RBR table (%s)", e.getMessage())
                        .isEqualTo(FEATURE_NOT_SUPPORTED);
                probe("rbr_explicit_region_unique_index", "rejected " + e.getSQLState() + ": " + e.getMessage());
            }
        }

        awaitRanges(REGION_DB, "row_post", REBALANCE, ranges -> {
            assertVoterCount(ranges, 5);
            assertVoterDistribution(ranges);
            assertRegionLossSurvivable(ranges, REGIONS);
        });
    }

    /**
     * The single-region (refresh-session) shape in a zone-survival database pinned to region-a:
     * writes and reads survive one zone failure, a second failure in the same region makes the
     * table unavailable (the documented zone-versus-region trade-off), and both zones recover with
     * their data.
     */
    @Test
    @Order(4)
    void singleRegionTableSurvivesZoneFailureButNotRegionFailure() throws SQLException {
        sessionToken = "session-" + UUID.randomUUID();
        insertSession(NODE_A1, sessionToken);

        cluster.kill(cluster.node(NODE_A3));
        awaitSqlSuccess("write a session after losing zone a3", AVAILABILITY, NODE_A1, ZONE_DB,
                sessionInsert("session-after-a3-" + UUID.randomUUID()));
        awaitSqlSuccess("read the pre-outage session after losing zone a3", AVAILABILITY, NODE_A2, ZONE_DB,
                sessionSelect(sessionToken));

        cluster.kill(cluster.node(NODE_A2));
        awaitUnavailable("the region-pinned session table after losing two zones of its region",
                NODE_A1, ZONE_DB, sessionSelect(sessionToken));

        cluster.restart(cluster.node(NODE_A3));
        cluster.restart(cluster.node(NODE_A2));
        awaitRanges(ZONE_DB, "zone_session", RECOVERY, ranges -> {
            assertVoterCount(ranges, 3);
            assertContainedIn(ranges, REGION_A);
        });
        awaitSqlSuccess("read the pre-outage session after zone recovery", AVAILABILITY, NODE_A2, ZONE_DB,
                sessionSelect(sessionToken));
    }

    /**
     * Region-b is killed whole (two nodes). Rows homed in the dead region stay writable, ordinary
     * and GLOBAL writes succeed, leaseholders stay in live regions, a duplicate insert on the
     * globally unique index is characterised (it succeeded on v25.3.2), and after the restart the
     * five-voter topology and every outage-time row are back.
     */
    @Test
    @Order(5)
    void regionSurvivingDataStaysAvailableDuringRegionFailure() throws SQLException {
        cluster.kill(cluster.node(NODE_B1));
        cluster.kill(cluster.node(NODE_B2));

        UUID deadRegionPost = UUID.randomUUID();
        awaitSqlSuccess("write a row homed in the dead region", AVAILABILITY, NODE_A1, REGION_DB,
                postInsertWithRegion(deadRegionPost, baselineAuthor, "homed in the dead region", REGION_B));
        insertedPosts.add(deadRegionPost);

        UUID livePost = UUID.randomUUID();
        awaitSqlSuccess("write a row while a region is down", AVAILABILITY, NODE_A1, REGION_DB,
                postInsert(livePost, baselineAuthor, null, "written during the outage", uniqueProbe()));
        insertedPosts.add(livePost);
        try (Connection connection = cluster.connect(NODE_C1, REGION_DB)) {
            assertThat(singleString(connection,
                    "SELECT body FROM row_post WHERE id = '" + deadRegionPost + "'"))
                    .as("a row homed in the dead region is readable from a surviving region")
                    .isEqualTo("homed in the dead region");
            assertThat(singleString(connection,
                    "SELECT body FROM row_post WHERE id = '" + livePost + "'"))
                    .as("a row written during the outage is readable from another region")
                    .isEqualTo("written during the outage");
        }

        String globalEmail = uniqueEmail();
        awaitSqlSuccess("write a GLOBAL row while a region is down", AVAILABILITY, NODE_A1, REGION_DB,
                "INSERT INTO global_account (email, handle) VALUES ('"
                        + globalEmail + "', '" + uniqueHandle() + "')");
        try (Connection connection = cluster.connect(NODE_C1, REGION_DB)) {
            assertThat(count(connection, "SELECT count(*) FROM global_account WHERE email = '"
                    + globalEmail + "'"))
                    .as("a GLOBAL row written during the outage is readable from another region")
                    .isEqualTo(1);
        }

        outageUniquePost = attemptUniqueInsertDuringOutage();
        probe("rbr_unique_insert_during_region_b_outage", outageUniquePost.succeeded()
                ? "succeeded"
                : "failed sqlState=" + outageUniquePost.sqlState());

        awaitRanges(REGION_DB, "row_post", AVAILABILITY,
                rangeTopology -> assertLeaseHoldersIn(rangeTopology, SURVIVING_AFTER_B_LOSS));

        cluster.restart(cluster.node(NODE_B1));
        cluster.restart(cluster.node(NODE_B2));
        awaitRanges(REGION_DB, "row_post", RECOVERY, ranges -> {
            assertVoterCount(ranges, 5);
            assertVoterDistribution(ranges);
            assertRegionLossSurvivable(ranges, REGIONS);
        });
        awaitSqlSuccess("read the dead-region row from the recovered region", AVAILABILITY, NODE_B1, REGION_DB,
                "SELECT count(*) FROM row_post WHERE id = '" + deadRegionPost + "'");

        try (Connection connection = cluster.connect(NODE_A1, REGION_DB)) {
            long found = count(connection, "SELECT count(*) FROM row_post WHERE unique_probe = '"
                    + outageUniquePost.probe() + "'");
            assertThat(found)
                    .as("the characterisation row exists exactly when its insert reported success")
                    .isEqualTo(outageUniquePost.succeeded() ? 1 : 0);
        }
    }

    /**
     * The whole primary region is killed. The region-pinned session table is unavailable (its
     * design), while a row homed in the dead primary region is still writable and readable through
     * the surviving regions, and the GLOBAL table keeps accepting writes. After the restart the
     * pinned table has its three voters back and uniqueness still holds.
     */
    @Test
    @Order(6)
    void wholePrimaryRegionLossKeepsRegionSurvivingDataAvailable() throws SQLException {
        cluster.kill(cluster.node(NODE_A1));
        cluster.kill(cluster.node(NODE_A2));
        cluster.kill(cluster.node(NODE_A3));

        awaitUnavailable("the region-pinned session table while its whole region is down",
                NODE_B1, ZONE_DB, sessionSelect(sessionToken));

        UUID primaryHomed = UUID.randomUUID();
        awaitSqlSuccess("write a row homed in the dead primary region", RECOVERY, NODE_B1, REGION_DB,
                postInsertWithRegion(primaryHomed, baselineAuthor, "homed in the dead primary", REGION_A));
        insertedPosts.add(primaryHomed);
        try (Connection connection = cluster.connect(NODE_C1, REGION_DB)) {
            assertThat(singleString(connection,
                    "SELECT body FROM row_post WHERE id = '" + primaryHomed + "'"))
                    .as("a row homed in the dead primary region stays readable")
                    .isEqualTo("homed in the dead primary");
        }

        String outageEmail = uniqueEmail();
        awaitSqlSuccess("write a GLOBAL row while the primary region is down", RECOVERY, NODE_C1, REGION_DB,
                "INSERT INTO global_account (email, handle) VALUES ('"
                        + outageEmail + "', '" + uniqueHandle() + "')");

        cluster.restart(cluster.node(NODE_A1));
        cluster.restart(cluster.node(NODE_A2));
        cluster.restart(cluster.node(NODE_A3));

        awaitRanges(ZONE_DB, "zone_session", RECOVERY, ranges -> {
            assertVoterCount(ranges, 3);
            assertContainedIn(ranges, REGION_A);
        });
        awaitRanges(REGION_DB, "row_post", RECOVERY, ranges -> {
            assertVoterCount(ranges, 5);
            assertVoterDistribution(ranges);
            assertRegionLossSurvivable(ranges, REGIONS);
        });
        awaitSqlSuccess("read the session after the primary region returns", AVAILABILITY,
                NODE_A1, ZONE_DB, sessionSelect(sessionToken));
        awaitSqlSuccess("read the dead-primary row after the primary region returns", AVAILABILITY,
                NODE_A1, REGION_DB, "SELECT count(*) FROM row_post WHERE id = '" + primaryHomed + "'");

        assertSqlState(NODE_A1, REGION_DB,
                "INSERT INTO global_account (email, handle) VALUES ('"
                        + baselineAuthorEmail + "', '" + uniqueHandle() + "')",
                SQLErrorCodes.UNIQUE_VIOLATION);
    }

    /**
     * Final sweep after every outage: no learners, the region-loss quorum invariant still holds,
     * the pinned table is still contained in its region, no schema-change job failed, and every
     * account and post the suite wrote is still present exactly once.
     */
    @Test
    @Order(7)
    void recoverySweep() throws SQLException {
        awaitRanges(REGION_DB, "row_post", REBALANCE, ranges -> {
            assertLiveReplicasOnly(ranges);
            assertVoterCount(ranges, 5);
            assertRegionLossSurvivable(ranges, REGIONS);
        });
        awaitRanges(ZONE_DB, "zone_session", REBALANCE, ranges -> {
            assertVoterCount(ranges, 3);
            assertContainedIn(ranges, REGION_A);
        });
        try (Connection connection = cluster.connect(NODE_A1, "defaultdb")) {
            assertThat(count(connection, "SELECT count(*) FROM [SHOW JOBS] WHERE status = 'failed'"))
                    .as("no schema change job is left failed")
                    .isZero();
        }
        try (Connection connection = cluster.connect(NODE_A1, REGION_DB)) {
            for (UUID post : insertedPosts) {
                assertThat(count(connection, "SELECT count(*) FROM row_post WHERE id = '" + post + "'"))
                        .as("post %s written by the suite is durable", post)
                        .isEqualTo(1);
            }
            for (UUID account : insertedAccounts) {
                assertThat(count(connection, "SELECT count(*) FROM global_account WHERE id = '" + account + "'"))
                        .as("account %s written by the suite is durable", account)
                        .isEqualTo(1);
            }
        }
    }

    /**
     * Reports which mechanisms exist on the pinned image, without letting an unsupported preview
     * feature fail the certificate: a secondary region is recorded on an RBR-free database, a super
     * region must contain the regional table's replicas when accepted, and a cross-database FK must
     * be rejected before {@code sql.cross_db_fks.enabled} and accepted after it.
     */
    @Test
    @Order(8)
    void recordCapabilityProbes() throws SQLException {
        try (Connection connection = cluster.connect(NODE_A1, "defaultdb")) {
            Map<String, String> probeDatabase = rowOf(rows(connection, "SHOW DATABASES"), "database_name", PROBE_DB);
            assertThat(probeDatabase.get("secondary_region"))
                    .as("a secondary region is recorded on an RBR-free database")
                    .isEqualTo(REGION_C);
            probe("secondary_region", "accepted (but unsupported together with REGIONAL BY ROW tables)");
        }

        boolean superRegionApplied = false;
        try (Connection connection = cluster.connect(NODE_A1, PROBE_SUPER_DB)) {
            execute(connection, "SET enable_super_regions = 'on'");
            execute(connection, "ALTER DATABASE " + PROBE_SUPER_DB
                    + " ADD SUPER REGION 'sr-a' VALUES '" + REGION_A + "'");
            superRegionApplied = true;
            probe("super_region", "supported");
        } catch (SQLException e) {
            probe("super_region", "unsupported: " + e.getSQLState() + " " + e.getMessage());
        }
        if (superRegionApplied) {
            awaitRanges(PROBE_SUPER_DB, "probe_regional", REBALANCE, ranges -> assertContainedIn(ranges, REGION_A));
            probe("super_region_replica_containment", "verified");
        }

        String createProbeTable = "CREATE TABLE fk_probe (user_id uuid REFERENCES "
                + REGION_DB + ".global_account (id))";
        boolean settingAvailable = true;
        try (Connection connection = cluster.connect(NODE_A1, PROBE_DB)) {
            try {
                execute(connection, "SET CLUSTER SETTING sql.cross_db_fks.enabled = false");
            } catch (SQLException e) {
                settingAvailable = false;
                probe("cross_db_fk", "setting unavailable: " + e.getMessage());
            }
            if (settingAvailable) {
                boolean rejected = false;
                String message = "";
                try {
                    execute(connection, createProbeTable);
                } catch (SQLException e) {
                    rejected = true;
                    message = e.getSQLState() + " " + e.getMessage();
                }
                probe("cross_db_fk_rejected_by_default", rejected + " (" + message + ")");
                assertThat(rejected).as("a cross-database FK must be rejected by default").isTrue();
                execute(connection, "SET CLUSTER SETTING sql.cross_db_fks.enabled = true");
            }
        }
        if (settingAvailable) {
            await("a cross-database FK after enabling the setting", AVAILABILITY, () -> {
                try (Connection connection = cluster.connect(NODE_A1, PROBE_DB)) {
                    execute(connection, "DROP TABLE IF EXISTS fk_probe");
                    execute(connection, createProbeTable);
                    return true;
                } catch (SQLException e) {
                    return false;
                }
            });
            try (Connection connection = cluster.connect(NODE_A1, PROBE_DB)) {
                execute(connection, "DROP TABLE fk_probe");
            }
            probe("cross_db_fk_after_enabling", "accepted");
        }
    }

    private record UniquePostAttempt(UUID id, String probe, boolean succeeded, String sqlState) {
    }

    private UniquePostAttempt attemptUniqueInsertDuringOutage() {
        UUID id = UUID.randomUUID();
        String probe = uniqueProbe();
        try (Connection connection = cluster.connect(NODE_A1, REGION_DB)) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET statement_timeout = '30s'");
            }
            execute(connection, postInsert(id, baselineAuthor, null,
                    "unique probe during the region outage", probe));
            insertedPosts.add(id);
            return new UniquePostAttempt(id, probe, true, null);
        } catch (SQLException e) {
            return new UniquePostAttempt(id, probe, false, e.getSQLState());
        }
    }

    private UUID insertGlobal(String node, String email, String handle) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection connection = cluster.connect(node, REGION_DB)) {
            execute(connection, "INSERT INTO global_account (id, email, handle) VALUES ('"
                    + id + "', '" + email + "', '" + handle + "')");
        }
        insertedAccounts.add(id);
        return id;
    }

    private void insertSession(String node, String token) throws SQLException {
        try (Connection connection = cluster.connect(node, ZONE_DB)) {
            execute(connection, sessionInsert(token));
        }
    }

    private static String sessionInsert(String token) {
        return "INSERT INTO zone_session (user_id, token_hash, expires_at) VALUES ('"
                + UUID.randomUUID() + "', '" + token + "', now() + interval '30 days')";
    }

    private static String sessionSelect(String token) {
        return "SELECT count(*) FROM zone_session WHERE token_hash = '" + token + "'";
    }

    private static String postInsert(UUID id, UUID author, UUID replyTo, String body, String uniqueProbe) {
        return "INSERT INTO row_post (id, author_id, reply_to_id, body, unique_probe) VALUES ('"
                + id + "', '" + author + "', "
                + (replyTo == null ? "NULL" : "'" + replyTo + "'") + ", '"
                + body + "', '" + uniqueProbe + "')";
    }

    private static String postInsertWithRegion(UUID id, UUID author, String body, String region) {
        return "INSERT INTO row_post (id, author_id, body, unique_probe, crdb_region) VALUES ('"
                + id + "', '" + author + "', '" + body + "', '"
                + uniqueProbe() + "', '" + region + "')";
    }

    private void assertSqlState(String node, String database, String sql, String expectedState)
            throws SQLException {
        try (Connection connection = cluster.connect(node, database)) {
            execute(connection, sql);
            throw new AssertionError(
                    "expected SQLSTATE " + expectedState + " but the statement succeeded: " + sql);
        } catch (SQLException e) {
            assertThat(e.getSQLState())
                    .as("SQLSTATE of: %s (%s)", sql, e.getMessage())
                    .isEqualTo(expectedState);
        }
    }

    private void awaitSqlSuccess(String what, Duration timeout, String node, String database, String sql) {
        await(what, timeout, () -> {
            try (Connection connection = cluster.connect(node, database)) {
                execute(connection, sql);
                return true;
            } catch (SQLException e) {
                throw new IllegalStateException("SQLState=" + e.getSQLState() + " " + e.getMessage(), e);
            }
        });
    }

    /**
     * The second half of a negative assertion: after a settle window (a leaseholder may keep
     * serving lease-based reads until its lease expires), the operation must keep failing for the
     * whole window and every attempt is bounded by {@code statement_timeout}. A single later
     * success fails the test.
     */
    private void awaitUnavailable(String what, String node, String database, String sql) {
        try (Connection connection = cluster.connect(node, database)) {
            execute(connection, "SET statement_timeout = '" + STATEMENT_TIMEOUT + "'");

            long settleDeadline = System.nanoTime() + UNAVAILABILITY_SETTLE.toNanos();
            boolean settled = false;
            while (System.nanoTime() < settleDeadline) {
                if (!attemptSucceeds(connection, sql)) {
                    settled = true;
                    break;
                }
                sleep(Duration.ofSeconds(2));
            }
            probe("unavailability_settling", what + " settled=" + settled);

            int attempts = 0;
            String last = "none";
            long deadline = System.nanoTime() + UNAVAILABILITY_WINDOW.toNanos();
            while (System.nanoTime() < deadline) {
                attempts++;
                try {
                    execute(connection, sql);
                    throw new AssertionError(
                            what + " unexpectedly succeeded while it should be unavailable");
                } catch (SQLException e) {
                    if (e.getSQLState() != null && e.getSQLState().startsWith("08")) {
                        throw new AssertionError("lost the gateway connection while probing " + what, e);
                    }
                    last = "SQLState=" + e.getSQLState() + " " + e.getMessage();
                }
                sleep(Duration.ofSeconds(2));
            }
            assertThat(attempts)
                    .as("attempts made while asserting that %s is unavailable", what)
                    .isGreaterThanOrEqualTo(3);
            probe("expected_unavailability", what + " (last " + last + ")");
        } catch (SQLException e) {
            throw new AssertionError("could not open the gateway connection for " + what, e);
        }
    }

    /** True when the probe succeeds; connection-level failures are not evidence about the table. */
    private static boolean attemptSucceeds(Connection connection, String sql) throws SQLException {
        try {
            execute(connection, sql);
            return true;
        } catch (SQLException e) {
            if (e.getSQLState() != null && e.getSQLState().startsWith("08")) {
                throw e;
            }
            return false;
        }
    }

    private void awaitRanges(String database, String table, Duration timeout,
                             Consumer<List<ClusterTopologyAssertions.RangeTopology>> assertions) {
        await("range topology of " + database + "." + table, timeout, () -> {
            try (Connection connection = cluster.connect(NODE_A1, database)) {
                assertions.accept(ranges(connection, database + "." + table));
                return true;
            } catch (SQLException e) {
                throw new IllegalStateException("SQLState=" + e.getSQLState() + " " + e.getMessage(), e);
            }
        });
    }

    private static Map<String, String> rowOf(List<Map<String, String>> rows, String key, String value) {
        return rows.stream()
                .filter(row -> value.equals(row.get(key)))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no row with " + key + "=" + value + " in " + rows));
    }

    /**
     * The config-SQL column name differs across versions, so read the last column rather than a name.
     */
    private static String zoneConfigSql(Connection connection, String target) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SHOW ZONE CONFIGURATION FOR " + target)) {
            if (!resultSet.next()) {
                throw new AssertionError("no zone configuration for " + target);
            }
            return resultSet.getString(resultSet.getMetaData().getColumnCount());
        }
    }

    private static String uniqueEmail() {
        return "verify-" + UUID.randomUUID() + "@example.test";
    }

    private static String uniqueHandle() {
        return "h" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private static String uniqueProbe() {
        return "p-" + UUID.randomUUID();
    }

    private static void probe(String name, String value) {
        System.out.println("[verification] " + name + "=" + value);
    }
}









