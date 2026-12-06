package com.example.social.api;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/**
 * The behavior lock of the joint post+upload path (planned, not built yet).
 *
 * <p>Planned journeys, mirroring the media {@code EndToEndTest} black-box style (HTTP only,
 * through {@code social-client} and {@code media-client}, no in-process ports, no registry
 * internals):
 *
 * <ol>
 *   <li>Boot the joint compose stack of {@code modules/social/deployment} with Testcontainers
 *       (workers, DB, object storage, RabbitMQ) before the Spring context runs the social
 *       registry's migrations; fail fast when the fixed host ports are taken by the dev stack.
 *   <li>Create a user through {@code SocialClient} (admin-key or anonymous until Gmail auth
 *       lands — see {@code planning/roadmap.md}).
 *   <li>Issue an upload permission through {@code MediaAdminClient} and upload an image through
 *       {@code MediaClient}; poll the queued upload status and read the original/variant.
 *   <li>Create a post referencing the finalized upload ({@code uploadKey} + file asset
 *       {@code version}) through {@code SocialClient}; read the post/feed and assert the media
 *       URLs resolve (200 on read).
 *   <li>Private-post variant: mint a download token and assert the credentialed read succeeds
 *       while the bare read is 403.
 * </ol>
 *
 * <p>Gradle entry: {@code ./gradlew :social-api:integrationTest} — the task builds both worker
 * jars and the media dev image and boots the joint compose file. Prerequisites: the social
 * endpoints, {@code SocialClient}, the joint {@code compose.yaml} (including the media stack),
 * and the user-auth decision.
 */
@Disabled("planned: social endpoints, SocialClient, and the joint compose stack do not exist yet")
class PostUploadEndToEndTest {

    @Test
    void postWithUploadWorkflow() {
        // Planned, not built yet.
    }
}
