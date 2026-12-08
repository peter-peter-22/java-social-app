package com.example.social.api.web;

import com.example.social.api.openapi.OpenApiConfig;
import com.example.social.api.post.CreatePost;
import com.example.social.api.post.ReadPost;
import com.example.social.api.security.SecurityConfiguration;
import com.example.social.contract.post.OriginalPost;
import com.example.social.contract.post.Post;
import com.example.social.contract.post.PostId;
import com.example.social.contract.post.QuotePost;
import com.example.social.contract.post.ReplyPost;
import com.example.social.contract.user.UserId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/**
 * The post endpoints: {@code POST /api/posts} creates a public text post authored by the caller,
 * {@code GET /api/posts/{id}} reads it. A missing or deleted post is 404, bad input is 400.
 */
@RestController
@RequestMapping("/api/posts")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "posts", description = "Create and read posts.")
public class PostController {
    private final CreatePost createPost;
    private final ReadPost readPost;

    @Operation(summary = "Create a post",
            description = "Creates a public text post authored by the caller (the access JWT subject).",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_JWT_SCHEME),
            responses = @ApiResponse(responseCode = "201", description = "Created."))
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PostResponse> create(JwtAuthenticationToken authentication,
                                        @Valid @RequestBody CreatePostRequest body) {
        var user = SecurityConfiguration.authenticatedUser(authentication.getToken());
        var post = createPost.create(new UserId(user.userId()), body.text());
        return ResponseEntity.status(HttpStatus.CREATED).body(PostResponse.of(post));
    }

    @Operation(summary = "Read a post",
            description = "A missing or deleted post is 404.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_JWT_SCHEME),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The post."),
                    @ApiResponse(responseCode = "404", description = "The post does not exist or was deleted.")})
    @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    PostResponse read(@PathVariable String id) {
        return PostResponse.of(readPost.read(new PostId(UUID.fromString(id))));
    }

    public record CreatePostRequest(@NotBlank @Size(max = Post.MAX_TEXT_LENGTH) String text) {
    }

    public record PostResponse(
            String id,
            String authorId,
            String kind,
            String text,
            @Nullable String replyToId,
            @Nullable String rootId,
            @Nullable String quotedPostId,
            Instant createdAt) {

        /**
         * The flat wire shape: the {@code kind} plus the pointers of that form. It stays flat (one
         * schema, nullable pointer properties) even though the domain has one type per form, so
         * the checked-in OpenAPI contract and the client do not follow the domain variants.
         */
        static PostResponse of(Post post) {
            return switch (post) {
                case OriginalPost ignored -> of(post, null, null, null);
                case ReplyPost reply -> of(post, reply.replyToId(), reply.rootId(), null);
                case QuotePost quote -> of(post, null, null, quote.quotedPostId());
            };
        }

        private static PostResponse of(Post post, @Nullable PostId replyToId, @Nullable PostId rootId,
                                       @Nullable PostId quotedPostId) {
            return new PostResponse(
                    post.id().value().toString(),
                    post.authorId().value().toString(),
                    post.kind().name(),
                    post.text(),
                    stringOf(replyToId),
                    stringOf(rootId),
                    stringOf(quotedPostId),
                    post.createdAt());
        }

        private static @Nullable String stringOf(@Nullable PostId id) {
            return id == null ? null : id.value().toString();
        }
    }
}
