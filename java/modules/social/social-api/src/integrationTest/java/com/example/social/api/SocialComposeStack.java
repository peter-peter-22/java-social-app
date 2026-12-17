package com.example.social.api;

import org.testcontainers.containers.ComposeContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Boots the joint social+media compose stack: the included media stack plus the media API container.
 * The social API itself boots in-process on its normal fixed port. The test and development stack
 * share one compose file.
 */
final class SocialComposeStack {
    private static final Duration STARTUP_TIMEOUT = Duration.ofMinutes(6);
    private static ComposeContainer compose;

    private SocialComposeStack() {
    }

    static synchronized void start() {
        if (compose != null) return;
        assertHostPortsFree();
        var composeFile = Path.of("..", "deployment", "compose.yaml").toFile();
        if (!composeFile.exists())
            throw new IllegalStateException("compose file not found: " + composeFile.getAbsolutePath());
        compose = new ComposeContainer(composeFile)
                .withEnv("HOST_UID", hostId("-u"))
                .withEnv("HOST_GID", hostId("-g"))
                .withEnv("MEDIA_ADMIN_KEY", "e2e-admin-key")
                .withStartupTimeout(STARTUP_TIMEOUT)
                .withExposedService("db", 26257, Wait.forListeningPort())
                .withExposedService("minio", 9000, Wait.forListeningPort())
                .withExposedService("rabbitmq", 5672, Wait.forListeningPort())
                .withExposedService("image-worker", 8092, Wait.forListeningPort())
                .withExposedService("video-worker", 8093, Wait.forListeningPort())
                .withExposedService("media-api", 8090, Wait.forListeningPort())
                .withLogConsumer("media-api", frame -> System.out.print("[media-api] " + frame.getUtf8String()))
                .withLogConsumer("image-worker", frame -> System.out.print("[image-worker] " + frame.getUtf8String()));
        compose.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> compose.stop()));
    }

    private static String hostId(String flag) {
        try {
            var process = new ProcessBuilder("id", flag).start();
            var value = new String(process.getInputStream().readAllBytes()).trim();
            if (process.waitFor() != 0) throw new IllegalStateException("id " + flag + " failed");
            return value;
        } catch (IOException e) {
            throw new IllegalStateException("could not read the host user id", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while reading the host user id", e);
        }
    }

    private static void assertHostPortsFree() {
        for (var port : new int[]{26257, 5672, 9000, 8082, 8084, 8090, 8100}) {
            try (var socket = new Socket()) {
                socket.connect(new InetSocketAddress("localhost", port), 250);
            } catch (IOException e) {
                continue;
            }
            throw new IllegalStateException(
                    "port " + port + " is in use — stop the development stacks first");
        }
    }
}
