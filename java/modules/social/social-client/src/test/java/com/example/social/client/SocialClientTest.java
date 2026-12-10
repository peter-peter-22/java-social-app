package com.example.social.client;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SocialClientTest {

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final SocialClient client = new SocialClient(builder, "http://localhost:8100");

    @Test
    void createPostSendsTheBearerTokenAndBody() {
        server.expect(requestTo("http://localhost:8100/api/posts"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(content().json("{\"text\":\"hello\"}"))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {"id":"p1","kind":"ORIGINAL","text":"hello",
                                 "author":{"id":"u1","handle":"ada","username":"Ada Lovelace","bio":"Pioneer"},
                                 "createdAt":"2026-01-01T00:00:00Z"}
                                """));

        var post = client.createPost("test-token", "hello");

        assertThat(post.id()).isEqualTo("p1");
        assertThat(post.author().id()).isEqualTo("u1");
        assertThat(post.author().handle()).isEqualTo("ada");
        assertThat(post.kind()).isEqualTo("ORIGINAL");
        assertThat(post.text()).isEqualTo("hello");
        server.verify();
    }

    @Test
    void getPostReadsThePost() {
        server.expect(requestTo("http://localhost:8100/api/posts/p1"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andRespond(withSuccess("""
                        {"id":"p1","kind":"ORIGINAL","text":"hello",
                         "author":{"id":"u1","handle":"ada","username":"Ada Lovelace","bio":null},
                         "createdAt":"2026-01-01T00:00:00Z"}
                        """, MediaType.APPLICATION_JSON));

        var post = client.getPost("test-token", "p1");

        assertThat(post.id()).isEqualTo("p1");
        assertThat(post.text()).isEqualTo("hello");
        assertThat(post.author().username()).isEqualTo("Ada Lovelace");
        server.verify();
    }

    @Test
    void getUserReadsThePublicProfile() {
        server.expect(requestTo("http://localhost:8100/api/users/ada"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andRespond(withSuccess("""
                        {"id":"u1","handle":"ada","username":"Ada Lovelace","bio":"Pioneer"}
                        """, MediaType.APPLICATION_JSON));

        var user = client.getUser("test-token", "ada");

        assertThat(user.id()).isEqualTo("u1");
        assertThat(user.handle()).isEqualTo("ada");
        assertThat(user.username()).isEqualTo("Ada Lovelace");
        assertThat(user.bio()).isEqualTo("Pioneer");
        server.verify();
    }

    @Test
    void createUploadPermissionSendsPurposeAndFileFacts() {
        server.expect(requestTo("http://localhost:8100/api/upload-permissions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(content().json(
                        "{\"purpose\":\"POST_IMAGE\",\"extension\":\"jpg\",\"contentType\":\"image/jpeg\"}"))
                .andRespond(withSuccess("""
                        {"receiptId":"r1","uploadKey":"cover","permission":"up1_token",
                         "expiresAt":"2026-12-10T12:15:00Z",
                         "upload":{"kind":"IMAGE","extension":"jpg","contentType":"image/jpeg",
                                   "maxBytes":25000000,"incomingTransformation":"post-image-original",
                                   "eagerTransformations":["post-image-feed"],"async":true}}
                        """, MediaType.APPLICATION_JSON));

        var issued = client.createUploadPermission("test-token", "POST_IMAGE", "jpg", "image/jpeg");

        assertThat(issued.receiptId()).isEqualTo("r1");
        assertThat(issued.uploadKey()).isEqualTo("cover");
        assertThat(issued.upload().incomingTransformation()).isEqualTo("post-image-original");
        assertThat(issued.upload().async()).isTrue();
        server.verify();
    }

    @Test
    void updateProfileSendsExplicitMediaActions() {
        server.expect(requestTo("http://localhost:8100/api/users/me/profile"))
                .andExpect(method(HttpMethod.PATCH))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(content().json("""
                        {"username":"New Name","profilePicture":{"action":"SET","receiptId":"r1"},
                         "profileBanner":{"action":"CLEAR"}}
                        """))
                .andRespond(withSuccess("""
                        {"id":"u1","handle":"ada","username":"New Name","bio":null,
                         "profilePicture":{"uploadKey":"cover","displayFormat":"IMAGE",
                           "original":{"asset":{"version":"123","deliveryProtocol":"IMAGE",
                             "contentType":"image/webp","extension":"webp",
                             "metadata":{"kind":"IMAGE","width":320,"height":240,"durationMs":null}},
                             "sourceTransformation":null},"variants":[]},
                         "profileBanner":null}
                        """, MediaType.APPLICATION_JSON));

        var updated = client.updateProfile("test-token", new SocialClient.UpdateProfileRequest(
                "New Name",
                new SocialClient.ProfileMediaChange("SET", "r1"),
                new SocialClient.ProfileMediaChange("CLEAR", null)));

        assertThat(updated.username()).isEqualTo("New Name");
        assertThat(updated.profilePicture().displayFormat()).isEqualTo("IMAGE");
        assertThat(updated.profileBanner()).isNull();
        server.verify();
    }
}
