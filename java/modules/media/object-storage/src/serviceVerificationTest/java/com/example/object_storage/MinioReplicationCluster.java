package com.example.object_storage;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.AccessMode;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;
import com.github.dockerjava.api.model.Volume;
import io.minio.BucketExistsArgs;
import io.minio.CopyObjectArgs;
import io.minio.CopySource;
import io.minio.GetObjectArgs;
import io.minio.GetObjectTagsArgs;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.ObjectWriteResponse;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.SetObjectTagsArgs;
import io.minio.StatObjectArgs;
import io.minio.UploadObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Item;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * The two-site bucket replication fixture of the MinIO service verification suite.
 *
 * <p>Two fresh, independent {@code pgsty/silo} servers ({@code minio-a}, {@code minio-b}) share
 * one Docker network. They are deliberately not site-replicated: the application uses independent
 * sites with per-bucket replication rules on the {@code media} bucket only. Each site keeps its
 * data in its own container filesystem, its own container host port is re-read after a restart
 * (Docker assigns a new random host port on every start), and administration runs through pinned
 * one-shot {@code pgsty/mc} containers with {@code MC_HOST_*} environment variables instead of
 * persistent alias state.
 *
 * <p>The fixture never reads server data directories. Every wait is a bounded poll on an
 * observable (S3 reads or the {@code mc replicate status --json} target state); failures print
 * source/destination object state, replication configuration/status and the server logs.
 */
final class MinioReplicationCluster implements AutoCloseable {

    static final String SERVER_IMAGE = "docker.io/pgsty/silo:RELEASE.2026-11-12T00-00-00Z";
    static final String MC_IMAGE = "docker.io/pgsty/mc:RELEASE.2026-11-12T00-00-00Z";

    static final String ACCESS_KEY = "minioadmin";
    static final String SECRET_KEY = "minioadmin";

    static final String SITE_A_NAME = "minio-a";
    static final String SITE_B_NAME = "minio-b";
    static final String SITE_A_ALIAS = "siteA";
    static final String SITE_B_ALIAS = "siteB";

    static final String REPLICATE_FLAGS = "delete,delete-marker,existing-objects";

    static final int S3_PORT = 9000;

    static final Duration POLL_INTERVAL = Duration.ofMillis(500);
    static final Duration S3_READY_TIMEOUT = Duration.ofSeconds(90);
    static final Duration REPLICATION_TIMEOUT = Duration.ofSeconds(90);
    static final Duration CATCHUP_TIMEOUT = Duration.ofSeconds(180);
    static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(120);
    static final Duration NEGATIVE_SETTLE = Duration.ofSeconds(3);
    private static final Duration MC_TIMEOUT = Duration.ofSeconds(45);

    record McResult(List<String> args, int exitCode, String stdout, String stderr) {

        boolean succeeded() {
            return exitCode == 0;
        }

        String command() {
            return "mc " + String.join(" ", args);
        }

        String output() {
            return (stdout + "\n" + stderr).strip();
        }

        String describe() {
            return command() + "\nexit code: " + exitCode
                    + "\n--- stdout ---\n" + stdout.strip()
                    + "\n--- stderr ---\n" + stderr.strip();
        }
    }

    record ObjectSnapshot(byte[] bytes, String contentType, String versionId, Map<String, String> tags) {
    }

    record VersionEntry(String versionId, boolean deleteMarker, boolean latest, long size,
                        ZonedDateTime lastModified) {
    }

    /**
     * One MinIO site. The Java client points at the mapped host port; the mc containers and the
     * replication targets use the container-network alias on port 9000.
     */
    static final class Site {
        private final String name;
        private final String alias;
        private final GenericContainer<?> container;
        private volatile int mappedPort;
        private volatile MinioClient client;

        Site(String name, String alias, GenericContainer<?> container, int mappedPort) {
            this.name = name;
            this.alias = alias;
            this.container = container;
            this.mappedPort = mappedPort;
            this.client = buildClient();
        }

        String name() {
            return name;
        }

        String alias() {
            return alias;
        }

        GenericContainer<?> container() {
            return container;
        }

        MinioClient client() {
            return client;
        }

        String mappedEndpoint() {
            return "http://" + container.getHost() + ":" + mappedPort;
        }

        String internalEndpoint() {
            return "http://" + name + ":" + S3_PORT;
        }

        private MinioClient buildClient() {
            return MinioClient.builder()
                    .endpoint(mappedEndpoint())
                    .credentials(ACCESS_KEY, SECRET_KEY)
                    .build();
        }

        /**
         * Docker assigns a new random host port every time a container is started again, so the
         * mapping must be re-read after each start. Testcontainers keeps the inspect response of
         * the first start, hence the direct inspect here.
         */
        private void refreshMappedPort() {
            for (int attempt = 0; attempt < 60; attempt++) {
                Integer port = inspectMappedS3Port();
                if (port != null) {
                    mappedPort = port;
                    return;
                }
                sleep(Duration.ofMillis(250));
            }
            throw new IllegalStateException("no S3 host port binding for " + name + " after restart");
        }

        private Integer inspectMappedS3Port() {
            var info = docker().inspectContainerCmd(container.getContainerId()).exec();
            var bindings = info.getNetworkSettings().getPorts().getBindings()
                    .get(new ExposedPort(S3_PORT));
            if (bindings == null || bindings.length == 0 || bindings[0] == null
                    || bindings[0].getHostPortSpec() == null) {
                return null;
            }
            return Integer.valueOf(bindings[0].getHostPortSpec());
        }

        private void rebuildClient() {
            MinioClient old = client;
            client = buildClient();
            if (old != null) {
                try {
                    old.close();
                } catch (Exception e) {
                    System.err.println("[verification] could not close the old client of " + name + ": " + e);
                }
            }
        }

        private void closeClient() {
            try {
                client.close();
            } catch (Exception e) {
                System.err.println("[verification] could not close the client of " + name + ": " + e);
            }
        }
    }

    private final Network network;
    private final List<GenericContainer<?>> siteContainers;
    private final Site siteA;
    private final Site siteB;
    private final Set<String> oneShotContainers = ConcurrentHashMap.newKeySet();
    private final String mediaBucket;
    private final String stagingBucket;
    private boolean closed;

    private MinioReplicationCluster(Network network, List<GenericContainer<?>> siteContainers,
                                     Site siteA, Site siteB, String mediaBucket, String stagingBucket) {
        this.network = network;
        this.siteContainers = List.copyOf(siteContainers);
        this.siteA = siteA;
        this.siteB = siteB;
        this.mediaBucket = mediaBucket;
        this.stagingBucket = stagingBucket;
    }

    static MinioReplicationCluster start() {
        Network network = Network.newNetwork();
        List<GenericContainer<?>> containers = new ArrayList<>();
        try {
            Site siteA = startSite(SITE_A_NAME, SITE_A_ALIAS, network, containers);
            Site siteB = startSite(SITE_B_NAME, SITE_B_ALIAS, network, containers);
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            MinioReplicationCluster cluster = new MinioReplicationCluster(
                    network, containers, siteA, siteB, "media-" + suffix, "staging-" + suffix);
            cluster.await("both S3 endpoints to answer on fresh sites", S3_READY_TIMEOUT,
                    () -> answers(siteA) && answers(siteB));
            return cluster;
        } catch (RuntimeException | Error e) {
            logContainers(containers);
            shutdown(containers, network);
            throw e;
        }
    }

    private static Site startSite(String name, String alias, Network network,
                                  List<GenericContainer<?>> containers) {
        GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(SERVER_IMAGE));
        container.withNetwork(network);
        container.withNetworkAliases(name);
        container.withExposedPorts(S3_PORT);
        container.withEnv(Map.of("MINIO_ROOT_USER", ACCESS_KEY, "MINIO_ROOT_PASSWORD", SECRET_KEY));
        container.withCommand("server", "/data");
        container.waitingFor(Wait.forHttp("/minio/health/ready").forPort(S3_PORT)
                .withStartupTimeout(Duration.ofSeconds(120)));
        containers.add(container);
        container.start();
        return new Site(name, alias, container, container.getMappedPort(S3_PORT));
    }

    Site siteA() {
        return siteA;
    }

    Site siteB() {
        return siteB;
    }

    Site peer(Site site) {
        return site == siteA ? siteB : siteA;
    }

    String mediaBucket() {
        return mediaBucket;
    }

    String stagingBucket() {
        return stagingBucket;
    }

    String remoteBucketUrl(Site target, String bucket) {
        return "http://" + ACCESS_KEY + ":" + SECRET_KEY + "@" + target.name() + ":" + S3_PORT + "/" + bucket;
    }

    static String aliasPath(Site site, String bucket) {
        return site.alias() + "/" + bucket;
    }

    /** Bounded polling on an observable. Probe failures are retried, never slept through. */
    void await(String what, Duration timeout, BooleanSupplier probe) {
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
                        "Timed out after " + timeout.toSeconds() + "s waiting for " + what + reason
                                + diagnostics(what), last);
            }
            sleep(POLL_INTERVAL);
        }
    }

    /**
     * Negative assertion with a bounded observation window: {@code absence} must stay true for
     * the whole window. Used for the regional-only staging object that must never replicate.
     */
    void awaitStableAbsence(String what, Duration observation, BooleanSupplier absence) {
        long deadline = System.nanoTime() + observation.toNanos();
        while (System.nanoTime() < deadline) {
            if (!absence.getAsBoolean()) {
                throw new AssertionError(what + " appeared within " + observation.toSeconds()
                        + "s" + diagnostics(what));
            }
            sleep(POLL_INTERVAL);
        }
    }

    /** SIGKILL through the Docker API; the same container is restarted later, keeping its data. */
    void kill(Site site) {
        docker().killContainerCmd(site.container().getContainerId()).exec();
        await("site " + site.name() + " to stop", Duration.ofSeconds(60),
                () -> !site.container().isRunning());
        System.out.println("[verification] killed " + site.name());
    }

    /** Starts the same container again: its data directory and network identity survive. */
    void restart(Site site) {
        docker().startContainerCmd(site.container().getContainerId()).exec();
        // Docker re-assigns the random host port on every start.
        site.refreshMappedPort();
        site.rebuildClient();
        System.out.println("[verification] restarted " + site.name() + " at " + site.mappedEndpoint());
        await("site " + site.name() + " to answer S3 again", S3_READY_TIMEOUT, () -> answers(site));
    }

    private static boolean answers(Site site) {
        try {
            site.client().listBuckets();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    McResult runMc(String... args) {
        DockerClient docker = docker();
        String containerId = docker.createContainerCmd(MC_IMAGE)
                .withNetworkMode(network.getId())
                .withEntrypoint("/usr/bin/mc")
                .withCmd(args)
                .withEnv("MC_HOST_" + SITE_A_ALIAS + "=" + networkUrl(siteA),
                        "MC_HOST_" + SITE_B_ALIAS + "=" + networkUrl(siteB),
                        "MC_DISABLE_PAGER=true")
                .withAttachStdout(true)
                .withAttachStderr(true)
                .withTty(false)
                .exec()
                .getId();
        oneShotContainers.add(containerId);
        try {
            docker.startContainerCmd(containerId).exec();
            Integer exitCode = docker.waitContainerCmd(containerId).start()
                    .awaitStatusCode(MC_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            Logs logs = readLogs(docker, containerId);
            if (exitCode == null) {
                docker.killContainerCmd(containerId).exec();
                throw new IllegalStateException("mc command timed out after " + MC_TIMEOUT.toSeconds()
                        + "s: " + command(args) + "\n--- stdout ---\n" + logs.stdout().strip()
                        + "\n--- stderr ---\n" + logs.stderr().strip());
            }
            return new McResult(List.of(args), exitCode, logs.stdout(), logs.stderr());
        } finally {
            oneShotContainers.remove(containerId);
            try {
                docker.removeContainerCmd(containerId).withForce(true).exec();
            } catch (RuntimeException ignored) {
                // Best effort: the fixture close removes whatever is left.
            }
        }
    }

    /**
     * Runs the production deployment bootstrap script ({@code configure-minio-replication.bash})
     * inside the pinned mc image, on the deployment network. The environment follows the Spring
     * {@code minio.*} variables, so the suite certifies the script that production deployments run.
     */
    McResult runReplicationBootstrap(Site homeSite) {
        Path script = bootstrapScript();
        String homeRegion = homeSite == siteA ? "region-a" : "region-b";
        Map<String, String> environment = new java.util.LinkedHashMap<>();
        environment.put("MINIO_HOME_REGION", homeRegion);
        environment.put("MINIO_MEDIA_BUCKET_NAME", mediaBucket);
        environment.put("MINIO_REGIONS_0_NAME", "region-a");
        environment.put("MINIO_REGIONS_0_ENDPOINT", siteA.internalEndpoint());
        environment.put("MINIO_REGIONS_0_ACCESS_KEY", ACCESS_KEY);
        environment.put("MINIO_REGIONS_0_SECRET_KEY", SECRET_KEY);
        environment.put("MINIO_REGIONS_1_NAME", "region-b");
        environment.put("MINIO_REGIONS_1_ENDPOINT", siteB.internalEndpoint());
        environment.put("MINIO_REGIONS_1_ACCESS_KEY", ACCESS_KEY);
        environment.put("MINIO_REGIONS_1_SECRET_KEY", SECRET_KEY);
        environment.put("MC_DISABLE_PAGER", "true");

        DockerClient docker = docker();
        String containerId = docker.createContainerCmd(MC_IMAGE)
                .withNetworkMode(network.getId())
                .withEntrypoint("/usr/bin/bash")
                .withCmd("/configure-minio-replication.bash")
                .withEnv(environment.entrySet().stream()
                        .map(entry -> entry.getKey() + "=" + entry.getValue())
                        .toList())
                .withBinds(new Bind(script.toString(), new Volume("/configure-minio-replication.bash"), AccessMode.ro))
                .withAttachStdout(true)
                .withAttachStderr(true)
                .withTty(false)
                .exec()
                .getId();
        oneShotContainers.add(containerId);
        try {
            docker.startContainerCmd(containerId).exec();
            Integer exitCode = docker.waitContainerCmd(containerId).start()
                    .awaitStatusCode(MC_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            Logs logs = readLogs(docker, containerId);
            if (exitCode == null) {
                docker.killContainerCmd(containerId).exec();
                throw new IllegalStateException("replication bootstrap timed out after "
                        + MC_TIMEOUT.toSeconds() + "s for " + homeRegion
                        + "\n--- stdout ---\n" + logs.stdout().strip()
                        + "\n--- stderr ---\n" + logs.stderr().strip());
            }
            return new McResult(List.of("configure-minio-replication.bash", homeRegion),
                    exitCode, logs.stdout(), logs.stderr());
        } finally {
            oneShotContainers.remove(containerId);
            try {
                docker.removeContainerCmd(containerId).withForce(true).exec();
            } catch (RuntimeException ignored) {
                // Best effort: the fixture close removes whatever is left.
            }
        }
    }

    private static Path bootstrapScript() {
        Path home = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        List<Path> candidates = List.of(
                home.resolve("../deployment/configure-minio-replication.bash").normalize(),
                home.resolve("modules/media/deployment/configure-minio-replication.bash").normalize(),
                home.resolve("java/modules/media/deployment/configure-minio-replication.bash").normalize());
        return candidates.stream()
                .filter(Files::isRegularFile)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "configure-minio-replication.bash not found in " + candidates));
    }

    McResult mcOrFail(String what, String... args) {
        McResult result = runMc(args);
        if (!result.succeeded()) {
            throw new IllegalStateException(what + " failed: " + result.describe() + diagnostics(what));
        }
        return result;
    }

    private static String networkUrl(Site site) {
        return "http://" + ACCESS_KEY + ":" + SECRET_KEY + "@" + site.name() + ":" + S3_PORT;
    }

    private static String command(String... args) {
        return "mc " + String.join(" ", args);
    }

    private record Logs(String stdout, String stderr) {
    }

    private static Logs readLogs(DockerClient docker, String containerId) {
        StringBuilder stdout = new StringBuilder();
        StringBuilder stderr = new StringBuilder();
        ResultCallback.Adapter<Frame> callback = new ResultCallback.Adapter<>() {
            @Override
            public void onNext(Frame frame) {
                String text = new String(frame.getPayload(), StandardCharsets.UTF_8);
                if (frame.getStreamType() == StreamType.STDERR) {
                    stderr.append(text);
                } else {
                    stdout.append(text);
                }
            }
        };
        docker.logContainerCmd(containerId)
                .withStdOut(true)
                .withStdErr(true)
                .withFollowStream(false)
                .exec(callback);
        try {
            callback.awaitCompletion(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new Logs(stdout.toString(), stderr.toString());
    }

    static boolean bucketExists(Site site, String bucket) {
        try {
            return site.client().bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
        } catch (Exception e) {
            throw new IllegalStateException("could not check bucket '" + bucket + "' on " + site.name(), e);
        }
    }

    static void makeBucket(Site site, String bucket) {
        try {
            site.client().makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
        } catch (Exception e) {
            throw new IllegalStateException("could not create bucket '" + bucket + "' on " + site.name(), e);
        }
    }

    static void put(MinioClient client, String bucket, String key, byte[] bytes,
                    String contentType, Map<String, String> tags) {
        try {
            var builder = PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                    .contentType(contentType);
            if (tags != null && !tags.isEmpty()) {
                builder.tags(tags);
            }
            client.putObject(builder.build());
        } catch (Exception e) {
            throw new IllegalStateException("could not put " + bucket + "/" + key, e);
        }
    }

    /** PutObject with {@code If-None-Match: *}: an existing staging key must never be replaced. */
    static void putRefusingReplacement(MinioClient client, String bucket, String key, byte[] bytes,
                                       String contentType, Map<String, String> tags) {
        try {
            var builder = PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                    .contentType(contentType)
                    .extraHeaders(Map.of("If-None-Match", "*"));
            if (tags != null && !tags.isEmpty()) {
                builder.tags(tags);
            }
            client.putObject(builder.build());
        } catch (Exception e) {
            throw new IllegalStateException("could not conditionally put " + bucket + "/" + key, e);
        }
    }

    /** UploadObject (file source) with {@code If-None-Match: *}. */
    static void uploadRefusingReplacement(MinioClient client, String bucket, String key, Path source,
                                          String contentType, Map<String, String> tags) {
        try {
            var builder = UploadObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .filename(source.toString())
                    .contentType(contentType)
                    .extraHeaders(Map.of("If-None-Match", "*"));
            if (tags != null && !tags.isEmpty()) {
                builder.tags(tags);
            }
            client.uploadObject(builder.build());
        } catch (Exception e) {
            throw new IllegalStateException("could not conditionally upload " + bucket + "/" + key, e);
        }
    }

    /** Current object read: bytes, content type, version id and tags from one GET + tag call. */
    static ObjectSnapshot current(MinioClient client, String bucket, String key) {
        try (var response = client.getObject(GetObjectArgs.builder()
                .bucket(bucket).object(key).build())) {
            byte[] bytes = response.readAllBytes();
            String contentType = response.headers().get("Content-Type");
            String versionId = response.headers().get("x-amz-version-id");
            Map<String, String> tags = client.getObjectTags(GetObjectTagsArgs.builder()
                    .bucket(bucket).object(key).build()).get();
            return new ObjectSnapshot(bytes, contentType, versionId, tags);
        } catch (Exception e) {
            throw new IllegalStateException("could not read current " + bucket + "/" + key, e);
        }
    }

    static boolean exists(MinioClient client, String bucket, String key) {
        try {
            client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
            return true;
        } catch (ErrorResponseException e) {
            if ("NoSuchKey".equals(e.errorResponse().code())) {
                return false;
            }
            throw new IllegalStateException("could not stat " + bucket + "/" + key, e);
        } catch (Exception e) {
            throw new IllegalStateException("could not stat " + bucket + "/" + key, e);
        }
    }

    static void setTags(MinioClient client, String bucket, String key, Map<String, String> tags) {
        try {
            client.setObjectTags(SetObjectTagsArgs.builder()
                    .bucket(bucket).object(key).tags(tags).build());
        } catch (Exception e) {
            throw new IllegalStateException("could not set tags on " + bucket + "/" + key, e);
        }
    }

    static void deleteCurrent(MinioClient client, String bucket, String key) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            throw new IllegalStateException("could not delete current " + bucket + "/" + key, e);
        }
    }

    static void deleteVersion(MinioClient client, String bucket, String key, String versionId) {
        try {
            client.removeObject(RemoveObjectArgs.builder()
                    .bucket(bucket).object(key).versionId(versionId).build());
        } catch (Exception e) {
            throw new IllegalStateException("could not delete version " + versionId + " of "
                    + bucket + "/" + key, e);
        }
    }

    static byte[] versionBytes(MinioClient client, String bucket, String key, String versionId) {
        try (var response = client.getObject(GetObjectArgs.builder()
                .bucket(bucket).object(key).versionId(versionId).build())) {
            return response.readAllBytes();
        } catch (Exception e) {
            throw new IllegalStateException("could not read version " + versionId + " of "
                    + bucket + "/" + key, e);
        }
    }

    static List<VersionEntry> versions(MinioClient client, String bucket, String key) {
        List<VersionEntry> entries = new ArrayList<>();
        try {
            for (var result : client.listObjects(ListObjectsArgs.builder()
                    .bucket(bucket).prefix(key).recursive(true).includeVersions(true).build())) {
                Item item = result.get();
                if (!item.objectName().equals(key)) {
                    continue;
                }
                entries.add(new VersionEntry(item.versionId(), item.isDeleteMarker(), item.isLatest(),
                        item.size(), item.lastModified()));
            }
            return entries;
        } catch (Exception e) {
            throw new IllegalStateException("could not list versions of " + bucket + "/" + key, e);
        }
    }

    static ObjectWriteResponse copy(MinioClient client, String sourceBucket, String sourceKey,
                                    String destinationBucket, String destinationKey,
                                    Map<String, String> extraHeaders) {
        try {
            var builder = CopyObjectArgs.builder()
                    .bucket(destinationBucket)
                    .object(destinationKey)
                    .source(CopySource.builder().bucket(sourceBucket).object(sourceKey).build());
            if (extraHeaders != null && !extraHeaders.isEmpty()) {
                builder.extraHeaders(extraHeaders);
            }
            return client.copyObject(builder.build());
        } catch (Exception e) {
            throw new IllegalStateException("could not copy " + sourceBucket + "/" + sourceKey
                    + " -> " + destinationBucket + "/" + destinationKey, e);
        }
    }

    /**
     * Waits until the bucket's remote replication target reports online in
     * {@code mc replicate status --json}. Returns the final status result for the probe record.
     */
    McResult awaitReplicationTargetOnline(Site source, String bucket) {
        String path = aliasPath(source, bucket);
        McResult[] last = {null};
        await("replication target of " + path + " to report online", HEALTH_TIMEOUT, () -> {
            McResult result = runMc("replicate", "status", "--json", path);
            last[0] = result;
            return result.succeeded() && result.output().contains("\"isOnline\":true");
        });
        return last[0];
    }

    String diagnostics(String phase) {
        StringBuilder dump = new StringBuilder("\n=== verification diagnostics (")
                .append(phase).append(") ===\n");
        for (Site site : List.of(siteA, siteB)) {
            dump.append("\n--- site ").append(site.name()).append(" (").append(site.alias())
                    .append(", ").append(site.mappedEndpoint())
                    .append(", running=").append(running(site)).append(") ---\n");
            if (running(site)) {
                try {
                    List<String> buckets = new ArrayList<>();
                    site.client().listBuckets().forEach(bucket -> buckets.add(bucket.name()));
                    dump.append("buckets: ").append(buckets).append('\n');
                } catch (Exception e) {
                    dump.append("buckets: <").append(e).append(">\n");
                }
                for (String bucket : List.of(mediaBucket, stagingBucket)) {
                    appendBucketState(dump, site, bucket);
                }
                try {
                    dump.append("replicate status:\n")
                            .append(runMc("replicate", "status", "--json", aliasPath(site, mediaBucket))
                                    .describe())
                            .append('\n');
                } catch (RuntimeException e) {
                    dump.append("replicate status: <").append(e).append(">\n");
                }
                try {
                    dump.append("replicate ls:\n")
                            .append(runMc("replicate", "ls", aliasPath(site, mediaBucket)).describe())
                            .append('\n');
                } catch (RuntimeException e) {
                    dump.append("replicate ls: <").append(e).append(">\n");
                }
            }
            dump.append("--- logs ").append(site.name()).append(" (tail) ---\n")
                    .append(logTail(site)).append('\n');
        }
        return dump.toString();
    }

    private void appendBucketState(StringBuilder dump, Site site, String bucket) {
        try {
            if (!site.client().bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
                dump.append("bucket ").append(bucket).append(": absent\n");
                return;
            }
            dump.append("bucket ").append(bucket).append(" versions:\n");
            for (var result : site.client().listObjects(ListObjectsArgs.builder()
                    .bucket(bucket).recursive(true).includeVersions(true).build())) {
                Item item = result.get();
                dump.append("  ").append(item.objectName()).append(" version=").append(item.versionId())
                        .append(item.isDeleteMarker() ? " DELETE-MARKER" : " size=" + item.size())
                        .append(item.isLatest() ? " latest" : "").append('\n');
            }
        } catch (Exception e) {
            dump.append("bucket ").append(bucket).append(": <").append(e).append(">\n");
        }
    }

    private static boolean running(Site site) {
        try {
            return site.container().isRunning();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String logTail(Site site) {
        try {
            String[] lines = site.container().getLogs().split("\n");
            int from = Math.max(0, lines.length - 120);
            return String.join("\n", List.of(lines).subList(from, lines.length));
        } catch (RuntimeException e) {
            return "<logs unavailable: " + e.getMessage() + ">";
        }
    }

    private static void logContainers(List<GenericContainer<?>> containers) {
        for (GenericContainer<?> container : containers) {
            try {
                System.err.println("--- site container logs ---\n" + container.getLogs());
            } catch (RuntimeException ignored) {
                // The container was never started.
            }
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        for (String id : new ArrayList<>(oneShotContainers)) {
            try {
                docker().removeContainerCmd(id).withForce(true).exec();
            } catch (RuntimeException ignored) {
                // Best effort.
            }
        }
        oneShotContainers.clear();
        siteA.closeClient();
        siteB.closeClient();
        shutdown(siteContainers, network);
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

    static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    private static DockerClient docker() {
        return DockerClientFactory.instance().client();
    }
}








