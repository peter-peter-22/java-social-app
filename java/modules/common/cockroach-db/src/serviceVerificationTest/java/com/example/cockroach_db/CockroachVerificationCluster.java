package com.example.cockroach_db;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.ExposedPort;
import org.testcontainers.DockerClientFactory;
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
 * The six-node, three-region, six-zone fixture of the multi-region verification suite.
 *
 * <p>Topology, chosen so every failure mode is real rather than nominal:
 * <ul>
 *   <li>{@code crdb-a1..a3} in {@code region-a}, zones {@code a1..a3}: the primary region. Three
 *       zones make a zone failure distinguishable from a region failure, and give the
 *       region-pinned table three voters to lose one at a time;</li>
 *   <li>{@code crdb-b1..b2} in {@code region-b}: the region killed during the region-failure
 *       scenario. Two nodes mean a real quorum test (losing 2 of 5 voters), not a trivial one;</li>
 *   <li>{@code crdb-c1} in {@code region-c}: the surviving second region.</li>
 * </ul>
 *
 * <p>Startup contract: every node runs {@code start} (never {@code start-single-node}) with a
 * {@code region} and a {@code zone} tier, advertises its network alias, keeps its store on disk
 * inside the container (a restart then keeps the data, with no external volume), and uses
 * {@code --max-offset=250ms} (the recommendation for {@code GLOBAL} tables). Every node joins
 * {@code crdb-a1} only: CockroachDB resolves the whole {@code --join} list at startup and exits on
 * an unresolvable name, and containers start one by one, so only the first alias is guaranteed to
 * exist. {@code --max-sql-memory=256MiB} is a floor, not a preference: a table-locality change
 * backfills through a BulkAdder that requests 32 MiB, and a 64 MiB SQL budget makes every locality
 * change retry forever. Ready means "JDBC answers on every mapped port and the cluster reports
 * three regions"; a listening socket is not enough.
 *
 * <p>Failure injection: {@code SIGKILL} through the Docker API, never {@code stop()}, because a
 * graceful stop drains leases and hides the failure under test. Recovery starts the <em>same</em>
 * container (never a re-create) so the data directory survives. Docker assigns a new random host
 * port on every start, so the fixture re-reads the SQL port binding from Docker after each restart;
 * Testcontainers keeps the inspect response of the first start and must not be trusted here.
 *
 * <p>Every wait is a bounded poll on an observable, and failures print the pool of cluster state
 * (databases, regions, ranges, zones, jobs) plus the container logs, so a red run is diagnosable
 * without re-running it. Cleanup stops all containers and the network even after a failed setup.
 *
 * <p>Not a Spring bean and not a JUnit extension: the scenarios stop and start nodes on purpose, so
 * the lifecycle is explicit and owned by the test class.
 */
final class CockroachVerificationCluster implements AutoCloseable {

    static final String IMAGE = "cockroachdb/cockroach:v25.3.2";

    static final String REGION_A = "region-a";
    static final String REGION_B = "region-b";
    static final String REGION_C = "region-c";

    static final String NODE_A1 = "crdb-a1";
    static final String NODE_A2 = "crdb-a2";
    static final String NODE_A3 = "crdb-a3";
    static final String NODE_B1 = "crdb-b1";
    static final String NODE_B2 = "crdb-b2";
    static final String NODE_C1 = "crdb-c1";

    private static final int SQL_PORT = 26257;
    private static final String USER = "root";
    private static final Duration POLL_INTERVAL = Duration.ofMillis(500);

    private record Spec(String name, String region, String zone) {
    }

    private static final List<Spec> SPECS = List.of(
            new Spec(NODE_A1, REGION_A, "a1"),
            new Spec(NODE_A2, REGION_A, "a2"),
            new Spec(NODE_A3, REGION_A, "a3"),
            new Spec(NODE_B1, REGION_B, "b1"),
            new Spec(NODE_B2, REGION_B, "b2"),
            new Spec(NODE_C1, REGION_C, "c1"));

    static final class Node {

        private final String name;
        private final String region;
        private final String zone;
        private final GenericContainer<?> container;
        private volatile int mappedSqlPort;

        Node(String name, String region, String zone, int mappedSqlPort, GenericContainer<?> container) {
            this.name = name;
            this.region = region;
            this.zone = zone;
            this.mappedSqlPort = mappedSqlPort;
            this.container = container;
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

        int mappedSqlPort() {
            return mappedSqlPort;
        }

        GenericContainer<?> container() {
            return container;
        }

        String sqlAddress() {
            return name + ":" + SQL_PORT;
        }

        String jdbcUrl(String database) {
            return jdbcUrl(database, 0);
        }

        String jdbcUrl(String database, int socketTimeoutSeconds) {
            return "jdbc:postgresql://" + container.getHost() + ":" + mappedSqlPort
                    + "/" + database
                    + "?sslmode=disable&connectTimeout=5&socketTimeout=" + socketTimeoutSeconds
                    + "&ApplicationName=cockroach-service-verification";
        }

        String locality() {
            return "region=" + region + ",zone=" + zone;
        }

        /**
         * Docker assigns a new random host port every time a container is started again, so the
         * mapping must be re-read after each start. Testcontainers keeps the inspect response of the
         * first start, hence the direct inspect here.
         */
        void refreshMappedSqlPort() {
            for (int attempt = 0; attempt < 60; attempt++) {
                Integer port = inspectMappedSqlPort();
                if (port != null) {
                    mappedSqlPort = port;
                    return;
                }
                sleep(Duration.ofMillis(250));
            }
            throw new IllegalStateException("no SQL host port binding for " + name + " after restart");
        }

        private Integer inspectMappedSqlPort() {
            var info = DockerClientFactory.instance().client()
                    .inspectContainerCmd(container.getContainerId()).exec();
            var bindings = info.getNetworkSettings().getPorts().getBindings()
                    .get(new ExposedPort(SQL_PORT));
            if (bindings == null || bindings.length == 0 || bindings[0] == null
                    || bindings[0].getHostPortSpec() == null) {
                return null;
            }
            return Integer.valueOf(bindings[0].getHostPortSpec());
        }
    }

    private final Network network;
    private final List<GenericContainer<?>> containers;
    private final List<Node> nodes;
    private boolean closed;

    private CockroachVerificationCluster(Network network, List<GenericContainer<?>> containers, List<Node> nodes) {
        this.network = network;
        this.containers = List.copyOf(containers);
        this.nodes = List.copyOf(nodes);
    }

    static CockroachVerificationCluster start() {
        Network network = Network.newNetwork();
        // CockroachDB resolves every --join host at startup and exits on an unresolvable name.
        // Containers start one by one, so only the first alias is guaranteed to exist; the other
        // nodes join the first node and are discovered from the cluster.
        String join = SPECS.getFirst().name() + ":" + SQL_PORT;
        List<GenericContainer<?>> containers = new ArrayList<>();
        List<Node> nodes = new ArrayList<>();
        try {
            for (Spec spec : SPECS) {
                GenericContainer<?> container = container(spec, network, join);
                containers.add(container);
                container.start();
            }
            for (int index = 0; index < SPECS.size(); index++) {
                Spec spec = SPECS.get(index);
                GenericContainer<?> container = containers.get(index);
                nodes.add(new Node(spec.name(), spec.region(), spec.zone(),
                        container.getMappedPort(SQL_PORT), container));
            }
            init(nodes.getFirst());
            CockroachVerificationCluster cluster = new CockroachVerificationCluster(network, containers, nodes);
            cluster.awaitReady();
            return cluster;
        } catch (RuntimeException | Error e) {
            logStartedNodes(nodes, containers);
            shutdown(containers, network);
            throw e;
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

    private static GenericContainer<?> container(Spec spec, Network network, String join) {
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
                // The schema-change backfill needs a 32 MiB BulkAdder on top of the SQL budget;
                // 64 MiB made every locality change retry forever.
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

    private void awaitReady() {
        await("every node answers SQL", Duration.ofSeconds(180), () -> {
            for (Node node : nodes) {
                if (!answers(node)) {
                    return false;
                }
            }
            return true;
        });
        await("the cluster reports three regions", Duration.ofSeconds(180), () -> {
            try (Connection connection = connect(NODE_A1, "defaultdb")) {
                return count(connection, "SELECT count(*) FROM [SHOW REGIONS FROM CLUSTER]") == 3;
            } catch (SQLException e) {
                throw new IllegalStateException("region probe failed: " + e.getMessage(), e);
            }
        });
    }

    private boolean answers(Node node) {
        return readinessFailure(node) == null;
    }

    /** Null when the node answers, otherwise the failure text (used by restart diagnostics). */
    private String readinessFailure(Node node) {
        try (Connection connection = DriverManager.getConnection(
                node.jdbcUrl("defaultdb", 10), USER, "");
             Statement statement = connection.createStatement()) {
            statement.executeQuery("SELECT 1").close();
            return null;
        } catch (SQLException | RuntimeException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    List<Node> nodes() {
        return nodes;
    }

    Node node(String name) {
        return nodes.stream()
                .filter(node -> node.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown node " + name));
    }

    Connection connect(String nodeName, String database) throws SQLException {
        return connect(node(nodeName), database);
    }

    Connection connect(Node node, String database) throws SQLException {
        return DriverManager.getConnection(node.jdbcUrl(database), USER, "");
    }

    static long count(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            if (!resultSet.next()) {
                throw new SQLException("no row returned by: " + sql);
            }
            return resultSet.getLong(1);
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
                    row.put(metaData.getColumnLabel(column).toLowerCase(Locale.ROOT), resultSet.getString(column));
                }
                rows.add(row);
            }
            return rows;
        }
    }

    /** SIGKILL through the Docker API: a graceful stop would drain leases and hide the failure. */
    void kill(Node node) {
        docker().killContainerCmd(node.container().getContainerId()).exec();
        await("node " + node.name() + " to stop", Duration.ofSeconds(60), () -> !node.container().isRunning());
    }

    /** Starts the same container again: its data directory and network identity survive. */
    void restart(Node node) {
        docker().startContainerCmd(node.container().getContainerId()).exec();
        // Docker re-assigns the random host port on every start.
        node.refreshMappedSqlPort();
        System.out.println("[verification] restarted " + node.name() + " via " + node.jdbcUrl("defaultdb"));
        String[] lastFailure = {"none"};
        await("node " + node.name() + " to answer SQL again", Duration.ofSeconds(180), () -> {
            String failure = readinessFailure(node);
            if (failure == null) {
                return true;
            }
            if (!failure.equals(lastFailure[0])) {
                lastFailure[0] = failure;
                System.out.println("[verification] waiting for " + node.name() + ": " + failure);
            }
            return false;
        });
    }

    private static DockerClient docker() {
        return DockerClientFactory.instance().client();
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

    String diagnostics(String phase) {
        StringBuilder dump = new StringBuilder("\n=== verification diagnostics (").append(phase).append(") ===\n");
        for (Node node : nodes) {
            dump.append("- node ").append(node.name()).append(' ').append(node.locality())
                    .append(" port=").append(node.mappedSqlPort())
                    .append(" running=").append(running(node)).append('\n');
        }
        appendQuery(dump, "SHOW DATABASES", "SHOW DATABASES");
        appendQuery(dump, "SHOW REGIONS FROM CLUSTER", "SHOW REGIONS FROM CLUSTER");
        appendQuery(dump, "SHOW ZONE CONFIGURATIONS", "SHOW ZONE CONFIGURATIONS");
        appendQuery(dump, "SHOW JOBS", "SELECT status, count(*) FROM [SHOW JOBS] GROUP BY status");
        appendQuery(dump, "ranges verify_region", "SHOW RANGES FROM DATABASE verify_region WITH DETAILS");
        appendQuery(dump, "ranges verify_zone", "SHOW RANGES FROM DATABASE verify_zone WITH DETAILS");
        for (Node node : nodes) {
            dump.append("\n--- logs ").append(node.name()).append(" (tail) ---\n").append(logTail(node)).append('\n');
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




