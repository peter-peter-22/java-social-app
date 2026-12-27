package com.example.social.api;

import com.example.media.client.MediaClient;
import com.example.media.contract.upload.UploadId;
import com.example.social.api.auth.EmailVerificationSender;
import com.example.social.client.SocialClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

/**
 * The behavior lock of the joint upload -> permission -> publish/update path. The social API runs
 * in-process on its fixed port and the joint compose stack supplies the media API, workers, database,
 * object storage, and RabbitMQ. Both services are driven over HTTP through their client modules.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestPropertySource(properties = {
        "social.media.base-url=http://localhost:8090",
        "social.media.admin-key=e2e-admin-key",
        "social.media-webhook.allowed-callers=0.0.0.0/0,::/0"
})
class PostUploadEndToEndTest {

    static {
        SocialComposeStack.start();
    }

    @DynamicPropertySource
    static void registerTestKey(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @MockitoBean
    EmailVerificationSender emailVerificationSender;

    private final SocialClient social = new SocialClient(RestClient.builder(), "http://localhost:8100");
    private final MediaClient media = new MediaClient(RestClient.builder(), "http://localhost:8090");

    @Test
    void postAndProfileMediaWorkflow() throws Exception {
        String email = "e2e-media@example.com";
        String password = "correct-horse-12";
        social.register(email, password, "E2E User", "e2e_media", null);
        social.verifyEmail(captureVerificationToken(email));
        var accessToken = social.login(email, password).accessToken();

        var postPermission = social.createUploadPermission(
                accessToken, "POST_IMAGE", "jpg", "image/jpeg");
        var postAttachment = uploadImage(accessToken, postPermission);
        var post = social.createPost(
                accessToken, "the first attached post", List.of(postPermission.receiptId()));

        assertThat(post.attachments()).singleElement().satisfies(response -> {
            assertThat(response.uploadId()).isEqualTo(postPermission.uploadId());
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
        var picture = uploadImage(accessToken, picturePermission);
        var updated = social.updateProfile(accessToken, new SocialClient.UpdateProfileRequest(
                "E2E Renamed",
                new SocialClient.ProfileMediaChange("SET", picturePermission.receiptId()),
                new SocialClient.ProfileMediaChange("CLEAR", null)));

        assertThat(updated.username()).isEqualTo("E2E Renamed");
        assertThat(updated.profilePicture()).isNotNull();
        assertThat(updated.profilePicture().uploadId()).isEqualTo(picturePermission.uploadId());
        assertThat(updated.profileBanner()).isNull();
        assertOriginalAndVariantsReadable(updated.profilePicture());

        var read = social.getUser(accessToken, "e2e_media");
        assertThat(read.profilePicture()).isNotNull();
        assertThat(read.profilePicture().displayFormat()).isEqualTo("IMAGE");
        assertThat(picture.uploadId().value().toString()).isEqualTo(picturePermission.uploadId());
        assertThat(postAttachment.uploadId().value().toString()).isEqualTo(postPermission.uploadId());
    }

    private String captureVerificationToken(String expectedEmail) {
        var recipient = ArgumentCaptor.forClass(String.class);
        var token = ArgumentCaptor.forClass(String.class);
        verify(emailVerificationSender).sendVerification(recipient.capture(), token.capture());
        assertThat(recipient.getValue()).isEqualTo(expectedEmail);
        return token.getValue();
    }

    private MediaClient.UploadResult uploadImage(String accessToken, SocialClient.IssuedUploadPermission permission) throws IOException {
        var bytes = new ClassPathResource("image.jpg").getContentAsByteArray();
        var requirements = permission.upload();
        var result = media.uploadImage(
                new MediaClient.UploadRequest(
                        permission.permission(),
                        requirements.extension(),
                        requirements.contentType(),
                        bytes.length,
                        requirements.eagerTransformations(),
                        requirements.incomingTransformation(),
                        requirements.async()),
                bytes,
                "upload." + requirements.extension(),
                requirements.contentType());
        assertThat(result.uploadId().value().toString()).isEqualTo(permission.uploadId());
        if (result.async()) {
            awaitUntil(() -> "READY".equals(
                            social.uploadReceiptStatus(accessToken, permission.receiptId()).status()),
                    Duration.ofSeconds(120));
        }
        return result;
    }

    private void assertOriginalAndVariantsReadable(SocialClient.MediaAttachmentResponse attachment) {
        var original = attachment.original().asset();
        var image = media.readOriginal(
                uploadIdOf(attachment), original.extension(), original.version());
        assertThat(image.content()).isNotEmpty();
        for (var variant : attachment.variants()) {
            var downloaded = media.readVariant(
                    uploadIdOf(attachment),
                    variant.transformationName(),
                    variant.asset().extension(),
                    variant.asset().version());
            assertThat(downloaded.content()).isNotEmpty();
        }
    }

    private static UploadId uploadIdOf(SocialClient.MediaAttachmentResponse attachment) {
        return new UploadId(UUID.fromString(attachment.uploadId()));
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
