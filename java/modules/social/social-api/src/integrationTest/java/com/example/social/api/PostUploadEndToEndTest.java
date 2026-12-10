package com.example.social.api;

import com.example.media.client.MediaClient;
import com.example.media.contract.upload.UploadAttemptStatus;
import com.example.social.api.auth.AuthService;
import com.example.social.client.SocialClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The behavior lock of the joint upload -> permission -> publish/update path. The social API runs
 * in-process on its fixed port and the joint compose stack supplies the media API, workers, database,
 * object storage, and RabbitMQ. Both services are driven over HTTP through their client modules.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestPropertySource(properties = {
        "social.media.base-url=http://localhost:8090",
        "social.media.admin-key=e2e-admin-key"
})
class PostUploadEndToEndTest {

    static {
        SocialComposeStack.start();
    }

    @DynamicPropertySource
    static void registerTestKey(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    AuthService authService;

    private final SocialClient social = new SocialClient(RestClient.builder(), "http://localhost:8100");
    private final MediaClient media = new MediaClient(RestClient.builder(), "http://localhost:8090");

    @Test
    void postAndProfileMediaWorkflow() throws Exception {
        authService.register("e2e-media@example.com", "correct-horse-12", "E2E User", "e2e_media", null);
        authService.verifyEmail(AuthService.lastVerificationTokenForTests());
        var accessToken = authService.login("e2e-media@example.com", "correct-horse-12").accessToken();

        var postPermission = social.createUploadPermission(
                accessToken, "POST_IMAGE", "jpg", "image/jpeg");
        var postAttachment = uploadImage(postPermission);
        var post = social.createPost(
                accessToken, "the first attached post", List.of(postPermission.receiptId()));

        assertThat(post.attachments()).singleElement().satisfies(response -> {
            assertThat(response.uploadKey()).isEqualTo(postPermission.uploadKey());
            assertThat(response.displayFormat()).isEqualTo("IMAGE");
            assertThat(response.original().asset().metadata().kind()).isEqualTo("IMAGE");
            assertThat(response.original().sourceTransformation()).isNotNull();
            assertThat(response.variants()).isNotEmpty();
        });
        assertOriginalAndVariantsReadable(post.attachments().getFirst());

        assertThatThrownBy(() -> social.createPost(
                accessToken, "reusing a receipt", List.of(postPermission.receiptId())))
                .isInstanceOfSatisfying(RestClientResponseException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        var picturePermission = social.createUploadPermission(
                accessToken, "PROFILE_PICTURE", "jpg", "image/jpeg");
        var picture = uploadImage(picturePermission);
        var updated = social.updateProfile(accessToken, new SocialClient.UpdateProfileRequest(
                "E2E Renamed",
                new SocialClient.ProfileMediaChange("SET", picturePermission.receiptId()),
                new SocialClient.ProfileMediaChange("CLEAR", null)));

        assertThat(updated.username()).isEqualTo("E2E Renamed");
        assertThat(updated.profilePicture()).isNotNull();
        assertThat(updated.profilePicture().uploadKey()).isEqualTo(picturePermission.uploadKey());
        assertThat(updated.profileBanner()).isNull();
        assertOriginalAndVariantsReadable(updated.profilePicture());

        var read = social.getUser(accessToken, "e2e_media");
        assertThat(read.profilePicture()).isNotNull();
        assertThat(read.profilePicture().displayFormat()).isEqualTo("IMAGE");
        assertThat(picture.uploadKey()).isEqualTo(picturePermission.uploadKey());
        assertThat(postAttachment.uploadKey()).isEqualTo(postPermission.uploadKey());
    }

    private MediaClient.UploadResult uploadImage(SocialClient.IssuedUploadPermission permission) throws IOException {
        var bytes = new ClassPathResource("image.jpg").getContentAsByteArray();
        var requirements = permission.upload();
        var result = media.uploadImage(
                new MediaClient.UploadRequest(
                        permission.permission(),
                        permission.uploadKey(),
                        requirements.extension(),
                        requirements.contentType(),
                        bytes.length,
                        requirements.eagerTransformations(),
                        requirements.incomingTransformation(),
                        requirements.async()),
                bytes,
                "upload." + requirements.extension(),
                requirements.contentType());
        assertThat(result.uploadKey()).isEqualTo(permission.uploadKey());
        if (result.async()) {
            awaitUntil(() -> media.uploadStatus(permission.uploadKey()).status() == UploadAttemptStatus.SUCCESS,
                    Duration.ofSeconds(120));
            assertThat(media.uploadStatus(permission.uploadKey()).version()).isNotNull();
        }
        return result;
    }

    private void assertOriginalAndVariantsReadable(SocialClient.MediaAttachmentResponse attachment) {
        var original = attachment.original().asset();
        var image = media.readOriginal(
                attachment.uploadKey(), original.extension(), original.version());
        assertThat(image.content()).isNotEmpty();
        for (var variant : attachment.variants()) {
            var downloaded = media.readVariant(
                    attachment.uploadKey(),
                    variant.transformationName(),
                    variant.asset().extension(),
                    variant.asset().version());
            assertThat(downloaded.content()).isNotEmpty();
        }
    }

    private static void awaitUntil(BooleanSupplier condition, Duration timeout) {
        var deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) return;
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for the media upload", e);
            }
        }
        throw new AssertionError("the media upload did not finalize within " + timeout);
    }
}
