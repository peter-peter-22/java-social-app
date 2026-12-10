package com.example.social.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * The client facade of the social service web API: create and read posts over HTTP, authenticated
 * with the access JWT. The wire format is the social API's JSON; no server internals are touched.
 */
@NullMarked
public final class SocialClient {

    /** The create-post request body. */
    public record CreatePostRequest(String text) {
    }

    /** The reusable public user view. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserResponse(String id, String handle, String username, @Nullable String bio) {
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
            String createdAt) {
    }

    private final RestClient restClient;

    public SocialClient(RestClient.Builder builder, String baseUrl) {
        this.restClient = builder.baseUrl(baseUrl).build();
    }

    /** Creates a post authored by the access token's subject. */
    public PostResponse createPost(String accessToken, String text) {
        return restClient.post()
                .uri("/api/posts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreatePostRequest(text))
                .retrieve()
                .body(PostResponse.class);
    }

    /** Reads a post; a missing or deleted post throws a 404 {@code RestClientResponseException}. */
    public PostResponse getPost(String accessToken, String id) {
        return restClient.get()
                .uri("/api/posts/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(PostResponse.class);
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
