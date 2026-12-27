package com.example.social.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * The client facade of the social service web API: register/verify/login, issue upload permissions,
 * create and read posts, read users, and update the caller's profile over HTTP, authenticated with
 * the access JWT. The wire format is the social API's JSON; no server internals are touched.
 */
@NullMarked
public final class SocialClient {

    /** The create-post request body. */
    public record CreatePostRequest(String text, @Nullable List<String> attachmentReceiptIds) {
    }

    /** The issue-upload-permission request body. */
    public record UploadPermissionRequest(String purpose, String extension, String contentType) {
    }

    /** The exact upload constraints the media client must send with the one-time token. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UploadRequirements(
            String kind,
            String extension,
            String contentType,
            long maxBytes,
            String incomingTransformation,
            List<String> eagerTransformations,
            boolean async) {
    }

    /** The one-time media permission, its upload id, and its social receipt. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IssuedUploadPermission(
            String receiptId,
            String uploadId,
            String permission,
            String expiresAt,
            UploadRequirements upload) {
    }

    /** The client-visible status of one upload receipt. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UploadReceiptStatusResponse(
            String receiptId,
            String uploadId,
            String status,
            String expiresAt) {
    }

    /** The reusable display view of one attached upload. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MediaAttachmentResponse(
            String uploadId,
            String displayFormat,
            OriginalMediaResponse original,
            List<MediaVariantResponse> variants) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OriginalMediaResponse(
            MediaAssetResponse asset,
            @Nullable TransformationResponse sourceTransformation) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TransformationResponse(String name, String versionId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MediaVariantResponse(
            String transformationName,
            String transformationVersionId,
            MediaAssetResponse asset) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MediaAssetResponse(
            String version,
            String deliveryProtocol,
            String contentType,
            String extension,
            MediaMetadataResponse metadata) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MediaMetadataResponse(String kind, int width, int height, @Nullable Long durationMs) {
    }

    /** The reusable public user view, including the current profile media snapshots. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserResponse(
            String id,
            String handle,
            String username,
            @Nullable String bio,
            @Nullable MediaAttachmentResponse profilePicture,
            @Nullable MediaAttachmentResponse profileBanner) {
    }

    /** The post as the API returns it; {@code createdAt} is the ISO-8601 wire string. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PostResponse(
            String id,
            String kind,
            String text,
            UserResponse author,
            @Nullable String replyToId,
            @Nullable String rootId,
            @Nullable String quotedPostId,
            String createdAt,
            List<MediaAttachmentResponse> attachments) {
    }

    /** One profile media action: KEEP, SET with a receipt id, or CLEAR. */
    public record ProfileMediaChange(String action, @Nullable String receiptId) {
    }

    /** The partial profile update body. Null fields are unchanged. */
    public record UpdateProfileRequest(
            @Nullable String username,
            @Nullable ProfileMediaChange profilePicture,
            @Nullable ProfileMediaChange profileBanner) {
    }

    /** The registration request body. */
    public record RegisterRequest(
            String email,
            String password,
            String username,
            String handle,
            @Nullable String bio) {
    }

    /** The verify-email request body. */
    public record VerifyEmailRequest(String token) {
    }

    /** The login request body. */
    public record LoginRequest(String email, String password) {
    }

    /** The login answer: the access token and its ISO-8601 expiry (the refresh token is a cookie). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LoginResponse(String accessToken, String expiresAt) {
    }

    private final RestClient restClient;

    public SocialClient(RestClient.Builder builder, String baseUrl) {
        this.restClient = builder.baseUrl(baseUrl).build();
    }

    /** Registers a pending account; the verification email carries the token to verify next. */
    public void register(String email, String password, String username, String handle, @Nullable String bio) {
        restClient.post()
                .uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(email, password, username, handle, bio))
                .retrieve()
                .toBodilessEntity();
    }

    /** Consumes a verification token and creates the verified account and public profile. */
    public void verifyEmail(String token) {
        restClient.post()
                .uri("/api/auth/verify-email")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new VerifyEmailRequest(token))
                .retrieve()
                .toBodilessEntity();
    }

    /** Logs in and returns the access token; the refresh token is delivered as a cookie. */
    public LoginResponse login(String email, String password) {
        return restClient.post()
                .uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, password))
                .retrieve()
                .body(LoginResponse.class);
    }

    /** Creates a post authored by the access token's subject. */
    public PostResponse createPost(String accessToken, String text) {
        return createPost(accessToken, text, List.of());
    }

    /** Creates a post with attachment receipts in display order. */
    public PostResponse createPost(String accessToken, String text, List<String> attachmentReceiptIds) {
        return restClient.post()
                .uri("/api/posts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreatePostRequest(text, attachmentReceiptIds))
                .retrieve()
                .body(PostResponse.class);
    }

    /** Issues one social upload receipt and its one-time media upload token. */
    public IssuedUploadPermission createUploadPermission(
            String accessToken, String purpose, String extension, String contentType) {
        return restClient.post()
                .uri("/api/upload-permissions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new UploadPermissionRequest(purpose, extension, contentType))
                .retrieve()
                .body(IssuedUploadPermission.class);
    }

    /** Updates the caller's display name and profile media. */
    public UserResponse updateProfile(String accessToken, UpdateProfileRequest request) {
        return restClient.patch()
                .uri("/api/users/me/profile")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(UserResponse.class);
    }

    /** Reads a post; a missing or deleted post throws a 404 {@code RestClientResponseException}. */
    public PostResponse getPost(String accessToken, String id) {
        return restClient.get()
                .uri("/api/posts/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(PostResponse.class);
    }

    /** Reads the authenticated user's upload receipt status from the social API. */
    public UploadReceiptStatusResponse uploadReceiptStatus(String accessToken, String receiptId) {
        return restClient.get()
                .uri("/api/upload-permissions/{receiptId}", receiptId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(UploadReceiptStatusResponse.class);
    }

    /** Reads a public profile by handle; an unknown user throws a 404 response exception. */
    public UserResponse getUser(String accessToken, String handle) {
        return restClient.get()
                .uri("/api/users/{handle}", handle)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(UserResponse.class);
    }
}
