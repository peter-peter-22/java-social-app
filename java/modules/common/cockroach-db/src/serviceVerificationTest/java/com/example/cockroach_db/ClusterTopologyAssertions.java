package com.example.cockroach_db;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Parses {@code SHOW RANGES ... WITH DETAILS} into the facts the certificate asserts, and checks the
 * invariants that make "survives one region" and "lives in one region" measurable.
 *
 * <p>Replica localities are the only place where placement is observable through SQL, so the
 * parsers here are defensive: they accept the array-like rendering CockroachDB prints for string
 * and integer arrays, and never depend on a specific range id, node id or leaseholder. Voter
 * counts are taken from the range descriptor, never from zone-config text (the config does not show
 * every derived field, and the descriptor is what Raft actually uses).
 *
 * <p>Region arithmetic: a three-region database that survives a region failure places five voters
 * per range as {@code 2+2+1}. The suite asserts both the documented multiset ({@link
 * #assertVoterDistribution}) and the guarantee that matters ({@link #assertRegionLossSurvivable}:
 * for every region, at least three voters remain outside it). The guarantee is the robust form; the
 * multiset documents the placement and surfaces a silent change in CockroachDB's defaults.
 *
 * <p>Counting voters per region assumes every replica is a voter: {@link #assertLiveReplicasOnly}
 * checks that the voter count equals the replica-locality count and that no non-voting or learner
 * replica exists before the region arithmetic is used. A zone-survival {@code REGIONAL BY TABLE}
 * table is different on purpose: it may have non-voters, which is why {@link #assertContainedIn}
 * looks at all replica localities.
 */
final class ClusterTopologyAssertions {

    private static final Pattern QUOTED = Pattern.compile("\"([^\"]*)\"");
    private static final Pattern INTEGER = Pattern.compile("\\d+");

    private ClusterTopologyAssertions() {
    }

    record RangeTopology(
            long rangeId,
            String leaseHolderLocality,
            List<String> replicaLocalities,
            int votingReplicas,
            int nonVotingReplicas,
            int learnerReplicas) {

        List<String> replicaRegions() {
            return replicaLocalities.stream().map(ClusterTopologyAssertions::regionOf).toList();
        }

        Map<String, Long> replicasByRegion() {
            Map<String, Long> counts = new LinkedHashMap<>();
            for (String region : replicaRegions()) {
                counts.merge(region, 1L, Long::sum);
            }
            return counts;
        }
    }

    static List<RangeTopology> ranges(Connection connection, String qualifiedTable) throws SQLException {
        String sql = "SHOW RANGES FROM TABLE " + qualifiedTable + " WITH DETAILS";
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            List<RangeTopology> ranges = new ArrayList<>();
            while (resultSet.next()) {
                ranges.add(new RangeTopology(
                        resultSet.getLong("range_id"),
                        resultSet.getString("lease_holder_locality"),
                        parseLocalities(resultSet.getString("replica_localities")),
                        countArray(resultSet.getString("voting_replicas")),
                        countArray(resultSet.getString("non_voting_replicas")),
                        countArray(resultSet.getString("learner_replicas"))));
            }
            assertThat(ranges)
                    .as("SHOW RANGES returned no ranges for %s", qualifiedTable)
                    .isNotEmpty();
            return ranges;
        }
    }

    static List<String> parseLocalities(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> localities = new ArrayList<>();
        Matcher matcher = QUOTED.matcher(raw);
        while (matcher.find()) {
            localities.add(matcher.group(1).trim());
        }
        if (localities.isEmpty()) {
            for (String part : raw.replace("{", "").replace("}", "").split(",")) {
                if (!part.isBlank()) {
                    localities.add(part.trim());
                }
            }
        }
        return localities;
    }

    static int countArray(String raw) {
        if (raw == null || raw.isBlank() || raw.equals("{}")) {
            return 0;
        }
        int count = 0;
        Matcher matcher = INTEGER.matcher(raw);
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    static String regionOf(String locality) {
        if (locality == null) {
            return "";
        }
        for (String tier : locality.split(",")) {
            String trimmed = tier.trim();
            if (trimmed.startsWith("region=")) {
                return trimmed.substring("region=".length());
            }
        }
        return "";
    }

    /**
     * Every replica is a voter and no learner exists. Only then does the replica locality list map
     * one-to-one to the voters, which the region invariants rely on.
     */
    static void assertLiveReplicasOnly(List<RangeTopology> ranges) {
        for (RangeTopology range : ranges) {
            assertThat(range.replicaLocalities())
                    .as("range %d: replica localities", range.rangeId())
                    .isNotEmpty();
            assertThat(range.votingReplicas())
                    .as("range %d: voters must correspond one-to-one with replica localities %s",
                            range.rangeId(), range.replicaLocalities())
                    .isEqualTo(range.replicaLocalities().size());
            assertThat(range.nonVotingReplicas())
                    .as("range %d: unexpected non-voting replicas", range.rangeId())
                    .isZero();
            assertThat(range.learnerReplicas())
                    .as("range %d: unexpected learner replicas", range.rangeId())
                    .isZero();
        }
    }

    static void assertVoterCount(List<RangeTopology> ranges, int expected) {
        assertLiveReplicasOnly(ranges);
        for (RangeTopology range : ranges) {
            assertThat(range.votingReplicas())
                    .as("range %d: expected %d voters, localities %s",
                            range.rangeId(), expected, range.replicaLocalities())
                    .isEqualTo(expected);
        }
    }

    /** The documented placement of a three-region database that survives a region failure: 2+2+1. */
    static void assertVoterDistribution(List<RangeTopology> ranges) {
        assertLiveReplicasOnly(ranges);
        for (RangeTopology range : ranges) {
            List<Long> counts = new ArrayList<>(range.replicasByRegion().values());
            counts.sort(Long::compareTo);
            assertThat(counts)
                    .as("range %d: voters per region must be 2+2+1, localities %s",
                            range.rangeId(), range.replicaLocalities())
                    .containsExactly(1L, 2L, 2L);
        }
    }

    /**
     * The actual region-survival guarantee: losing any single region leaves a Raft quorum (3 of 5).
     * Stronger and less brittle than asserting which region holds two replicas.
     */
    static void assertRegionLossSurvivable(List<RangeTopology> ranges, List<String> regions) {
        assertLiveReplicasOnly(ranges);
        for (RangeTopology range : ranges) {
            Map<String, Long> byRegion = range.replicasByRegion();
            for (String region : regions) {
                long outside = range.replicaLocalities().size() - byRegion.getOrDefault(region, 0L);
                assertThat(outside)
                        .as("range %d must keep a quorum without %s (voters per region %s)",
                                range.rangeId(), region, byRegion)
                        .isGreaterThanOrEqualTo(3);
            }
        }
    }

    static void assertRegionsCovered(List<RangeTopology> ranges, List<String> regions) {
        for (RangeTopology range : ranges) {
            assertThat(range.replicaRegions())
                    .as("range %d: replicas must cover every region, localities %s",
                            range.rangeId(), range.replicaLocalities())
                    .containsAll(regions);
        }
    }

    static void assertNoLearners(List<RangeTopology> ranges) {
        for (RangeTopology range : ranges) {
            assertThat(range.learnerReplicas())
                    .as("range %d: unexpected learner replicas", range.rangeId())
                    .isZero();
        }
    }

    /** All replicas of every range live in one region: the single-region table property. */
    static void assertContainedIn(List<RangeTopology> ranges, String region) {
        for (RangeTopology range : ranges) {
            assertThat(range.replicaRegions())
                    .as("range %d: every replica must live in %s, localities %s",
                            range.rangeId(), region, range.replicaLocalities())
                    .containsOnly(region);
        }
    }

    static void assertLeaseHoldersIn(List<RangeTopology> ranges, List<String> regions) {
        for (RangeTopology range : ranges) {
            assertThat(regionOf(range.leaseHolderLocality()))
                    .as("range %d: leaseholder %s must be in a live region %s",
                            range.rangeId(), range.leaseHolderLocality(), regions)
                    .isIn(regions);
        }
    }
}

