package com.example.media.registry;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * The CockroachDB fixtures of the media-registry verification suite on the pinned image
 * {@code cockroachdb/cockroach:v25.3.2}.
 *
 * <p>Two shapes, both fresh clusters on a private Docker network:
 * <ul>
 *   <li>{@link #startThreeRegions()} starts three nodes, one per region ({@code crdb-a} in
 *       {@code region-a}, {@code crdb-b} in {@code region-b}, {@code crdb-c} in {@code region-c}),
 *       for the multi-region database, row homing by gateway, and the global upload check;</li>
 *   <li>{@link #startOneRegion()} starts one {@code start-single-node} node with
 *       {@code --locality=region=test}, the development/single-region shape (replication factor
 *       one, one-region multi-region database).</li>
 * </ul>
 *
 * <p>Startup contract: every node advertises its network alias, keeps its store on disk inside the
 * container (no external volume), and uses {@code --max-sql-memory=256MiB} as a floor (a locality
 * backfill needs a 32 MiB BulkAdder on top of the SQL budget). Only {@code crdb-a} is in the
 * {@code --join} list: CockroachDB resolves the whole join list at startup and exits on an
 * unresolvable name, while containers start one by one. Ready means "JDBC answers on every mapped
 * port and the cluster reports the expected region count"; a listening socket is not enough.
 *
 * <p>Every wait is a bounded poll on an observable. Failures print databases, regions and the
 * container logs, so a red run is diagnosable without re-running it. Not a Spring bean and not a
 * JUnit extension: the test classes own the lifecycle.
 */
final class MediaRegistryVerificationCluster implements AutoCloseable {

    static final String IMAGE = "cockroachdb/cockroach:v25.3.2";

    static final String REGION_A = "region-a";
    static final String REGION_B = "region-b";
    static final String REGION_C = "region-c";
    static final String ONE_REGION = "test";

    static final String NODE_A = "crdb-a";
    static final String NODE_B = "crdb-b";
    static final String NODE_C = "crdb-c";
    static final String NODE_ONE = "crdb-one";

    private static final int SQL_PORT = 26257;
    private static final String USER = "root";
    private static final Duration POLL_INTERVAL = Duration.ofMillis(500);

    private record Spec(String name, String region, String zone) {
    }


    static final class Node {

        private final String name;
        private final String region;
        private final String zone;
        private final GenericContainer<?> container;
        private final int mappedSqlPort;

        private Node(String name, String region, String zone, GenericContainer<?> container,
                     int mappedSqlPort) {
            this.name = name;
            this.region = region;
            this.zone = zone;
            this.container = container;
            this.mappedSqlPort = mappedSqlPort;
        }

        String name() {
            return name;
        }

        String region() {
            return region;
        }

        String zone() {
            return zone;
        }

        GenericContainer<?> container() {
            return container;
        }

        int mappedSqlPort() {
            return mappedSqlPort;
        }

        String sqlAddress() {
            return name + ":" + SQL_PORT;
        }

        String jdbcUrl(String database) {
            return "jdbc:postgresql://" + container.getHost() + ":" + mappedSqlPort
                    + "/" + database
                    + "?sslmode=disable&connectTimeout=5&socketTimeout=30"
                    + "&ApplicationName=media-registry-service-verification";
        }

        String locality() {
            return zone == null ? "region=" + region : "region=" + region + ",zone=" + zone;
        }
    }

    private final Network network;
    private final List<GenericContainer<?>> containers;
    private final List<Node> nodes;
    private boolean closed;

    private MediaRegistryVerificationCluster(Network network, List<GenericContainer<?>> containers,
                                            List<Node> nodes) {
        this.network = network;
        this.containers = List.copyOf(containers);
        this.nodes = List.copyOf(nodes);
    }

    static MediaRegistryVerificationCluster startThreeRegions() {
        Network network = Network.newNetwork();
        String join = NODE_A + ":" + SQL_PORT;
        List<Spec> specs = List.of(
                new Spec(NODE_A, REGION_A, "a1"),
                new Spec(NODE_B, REGION_B, "b1"),
                new Spec(NODE_C, REGION_C, "c1"));
        List<GenericContainer<?>> containers = new ArrayList<>();
        List<Node> nodes = new ArrayList<>();
        try {
            for (Spec spec : specs) {
                GenericContainer<?> container = multiNodeContainer(spec, network, join);
                containers.add(container);
                container.start();
            }
            for (int index = 0; index < specs.size(); index++) {
                Spec spec = specs.get(index);
                GenericContainer<?> container = containers.get(index);
                nodes.add(new Node(spec.name(), spec.region(), spec.zone(), container,
                        container.getMappedPort(SQL_PORT)));
            }
            init(nodes.getFirst());
            MediaRegistryVerificationCluster cluster =
                    new MediaRegistryVerificationCluster(network, containers, nodes);
            cluster.awaitReady(3);
            return cluster;
        } catch (RuntimeException | Error e) {
            logStartedNodes(nodes, containers);
            shutdown(containers, network);
            throw e;
        }
    }

    static MediaRegistryVerificationCluster startOneRegion() {
        Network network = Network.newNetwork();
        List<GenericContainer<?>> containers = new ArrayList<>();
        List<Node> nodes = new ArrayList<>();
        try {
            GenericContainer<?> container = singleNodeContainer(network);
            containers.add(container);
            container.start();
            nodes.add(new Node(NODE_ONE, ONE_REGION, null, container,
                    container.getMappedPort(SQL_PORT)));
            MediaRegistryVerificationCluster cluster =
                    new MediaRegistryVerificationCluster(network, containers, nodes);
            cluster.awaitReady(1);
            return cluster;
        } catch (RuntimeException | Error e) {
            logStartedNodes(nodes, containers);
            shutdown(containers, network);
            throw e;
        }
    }

    private static GenericContainer<?> multiNodeContainer(Spec spec, Network network, String join) {
        GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(IMAGE));
        container.withNetwork(network);
        container.withNetworkAliases(spec.name());
        container.withExposedPorts(SQL_PORT);
        container.withCommand("start",
                "--insecure",
                "--listen-addr=0.0.0.0:" + SQL_PORT,
                "--http-addr=0.0.0.0:8080",
                "--advertise-addr=" + spec.name() + ":" + SQL_PORT,
                "--locality=region=" + spec.region() + ",zone=" + spec.zone(),
                "--join=" + join,
                "--store=path=/cockroach/cockroach-data",
                "--cache=128MiB",
                // The schema-change backfill needs a 32 MiB BulkAdder on top of the SQL budget.
                "--max-sql-memory=256MiB",
                "--max-offset=250ms");
        container.waitingFor(Wait.forListeningPort());
        container.withStartupTimeout(Duration.ofMinutes(3));
        return container;
    }

    private static GenericContainer<?> singleNodeContainer(Network network) {
        GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(IMAGE));
        container.withNetwork(network);
        container.withNetworkAliases(NODE_ONE);
        container.withExposedPorts(SQL_PORT);
        container.withCommand("start-single-node",
                "--insecure",
                "--locality=region=" + ONE_REGION,
                "--store=path=/cockroach/cockroach-data",
                "--cache=128MiB",
                "--max-sql-memory=256MiB",
                "--max-offset=250ms");
        container.waitingFor(Wait.forListeningPort());
        container.withStartupTimeout(Duration.ofMinutes(3));
        return container;
    }

    private static void init(Node first) {
        String lastOutput = "";
        for (String binary : List.of("cockroach", "/cockroach/cockroach")) {
            try {
                var result = first.container().execInContainer(
                        binary, "init", "--insecure", "--host=" + first.sqlAddress());
                lastOutput = (result.getStdout() + result.getStderr()).trim();
                if (result.getExitCode() == 0
                        || lastOutput.toLowerCase(Locale.ROOT).contains("already been initialized")) {
                    return;
                }
            } catch (IOException e) {
                lastOutput = e.getMessage();
                break;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while initializing the cluster", e);
            }
        }
        throw new IllegalStateException("cockroach init failed: " + lastOutput);
    }

    private void awaitReady(int expectedRegions) {
        await("every node answers SQL", Duration.ofSeconds(180), () -> {
            for (Node node : nodes) {
                if (!answers(node)) {
                    return false;
                }
            }
            return true;
        });
        await("the cluster reports " + expectedRegions + " region(s)", Duration.ofSeconds(180), () -> {
            try (Connection connection = connect(nodes.getFirst(), "defaultdb")) {
                return Integer.parseInt(singleString(connection,
                        "SELECT count(*) FROM [SHOW REGIONS FROM CLUSTER]")) == expectedRegions;
            } catch (SQLException e) {
                return false;
            }
        });
    }

    private static boolean answers(Node node) {
        try (Connection connection = DriverManager.getConnection(
                node.jdbcUrl("defaultdb"), USER, "");
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT 1")) {
            return resultSet.next();
        } catch (SQLException e) {
            return false;
        }
    }

    Node node(String name) {
        return nodes.stream()
                .filter(node -> node.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown node: " + name));
    }

    List<Node> nodes() {
        return nodes;
    }

    Connection connect(String node, String database) {
        return connect(node(node), database);
    }

    Connection connect(Node node, String database) {
        try {
            return DriverManager.getConnection(node.jdbcUrl(database), USER, "");
        } catch (SQLException e) {
            throw new IllegalStateException("could not connect to " + node.name() + "/" + database
                    + ": SQLState=" + e.getSQLState() + " " + e.getMessage(), e);
        }
    }

    String jdbcUrl(String node, String database) {
        return node(node).jdbcUrl(database);
    }


    static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    static List<Map<String, String>> rows(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            ResultSetMetaData metaData = resultSet.getMetaData();
            List<Map<String, String>> rows = new ArrayList<>();
            while (resultSet.next()) {
                Map<String, String> row = new LinkedHashMap<>();
                for (int column = 1; column <= metaData.getColumnCount(); column++) {
                    row.put(metaData.getColumnLabel(column).toLowerCase(Locale.ROOT),
                            resultSet.getString(column));
                }
                rows.add(row);
            }
            return rows;
        }
    }

    static String singleString(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            if (!resultSet.next()) {
                throw new SQLException("no row returned by: " + sql);
            }
            return resultSet.getString(1);
        }
    }

    static long singleLong(Connection connection, String sql) throws SQLException {
        return Long.parseLong(singleString(connection, sql));
    }

    /** Bounded polling on an observable. Probe failures are retried, never slept through. */
    static void await(String what, Duration timeout, BooleanSupplier probe) {
        long deadline = System.nanoTime() + timeout.toNanos();
        Throwable last = null;
        while (true) {
            try {
                if (probe.getAsBoolean()) {
                    return;
                }
            } catch (RuntimeException | Error e) {
                last = e;
            }
            if (System.nanoTime() >= deadline) {
                String reason = last == null
                        ? ""
                        : ": " + last.getClass().getSimpleName() + ": " + last.getMessage();
                throw new AssertionError(
                        "Timed out after " + timeout.toSeconds() + "s waiting for " + what + reason, last);
            }
            sleep(POLL_INTERVAL);
        }
    }

    static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    static void probe(String name, String value) {
        System.out.println("[verification] " + name + "=" + value);
    }


    String diagnostics(String phase) {
        StringBuilder dump = new StringBuilder("\n=== verification diagnostics (" + phase + ") ===\n");
        for (Node node : nodes) {
            dump.append("- node ").append(node.name()).append(' ').append(node.locality())
                    .append(" port=").append(node.mappedSqlPort())
                    .append(" running=").append(running(node)).append('\n');
        }
        appendQuery(dump, "SHOW DATABASES", "SHOW DATABASES");
        appendQuery(dump, "SHOW REGIONS FROM CLUSTER", "SHOW REGIONS FROM CLUSTER");
        appendQuery(dump, "SHOW ZONE CONFIGURATIONS", "SHOW ZONE CONFIGURATIONS");
        appendQuery(dump, "SHOW JOBS", "SELECT status, count(*) FROM [SHOW JOBS] GROUP BY status");
        for (Node node : nodes) {
            dump.append("\n--- logs ").append(node.name()).append(" (tail) ---\n").append(logTail(node))
                    .append('\n');
        }
        return dump.toString();
    }

    private boolean running(Node node) {
        try {
            return node.container().isRunning();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void appendQuery(StringBuilder dump, String title, String sql) {
        for (Node node : nodes) {
            if (!running(node)) {
                continue;
            }
            try (Connection connection = connect(node, "defaultdb")) {
                dump.append("\n--- ").append(title).append(" via ").append(node.name()).append(" ---\n");
                for (Map<String, String> row : rows(connection, sql)) {
                    dump.append(row).append('\n');
                }
                return;
            } catch (SQLException e) {
                dump.append("\n--- ").append(title).append(" via ").append(node.name())
                        .append(": ").append(e.getMessage()).append(" ---\n");
            }
        }
    }

    private static String logTail(Node node) {
        try {
            List<String> lines = Arrays.asList(node.container().getLogs().split("\n"));
            int from = Math.max(0, lines.size() - 200);
            return String.join("\n", lines.subList(from, lines.size()));
        } catch (RuntimeException e) {
            return "<logs unavailable: " + e.getMessage() + ">";
        }
    }

    private static void logStartedNodes(List<Node> nodes, List<GenericContainer<?>> containers) {
        for (Node node : nodes) {
            try {
                System.err.println("--- " + node.name() + " (" + node.locality() + ") logs ---\n"
                        + node.container().getLogs());
            } catch (RuntimeException ignored) {
                // The container was never started.
            }
        }
        if (!nodes.isEmpty()) {
            return;
        }
        for (GenericContainer<?> container : containers) {
            try {
                System.err.println("--- unnamed container logs ---\n" + container.getLogs());
            } catch (RuntimeException ignored) {
                // The container was never started.
            }
        }
    }

    private static void shutdown(List<GenericContainer<?>> containers, Network network) {
        for (GenericContainer<?> container : containers) {
            try {
                container.stop();
            } catch (RuntimeException ignored) {
                // Best effort: the suite already failed or finished.
            }
        }
        try {
            network.close();
        } catch (RuntimeException ignored) {
            // Best effort.
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        shutdown(containers, network);
    }
}

