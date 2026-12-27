package com.example.social.client;

import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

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
    void registerSendsThePendingRegistrationBody() {
        server.expect(requestTo("http://localhost:8100/api/auth/register"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {
                          "email": "ada@example.com",
                          "password": "correct-horse-12",
                          "username": "Ada Lovelace",
                          "handle": "ada",
                          "bio": "Pioneer"
                        }
                        """, JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.CREATED));

        client.register("ada@example.com", "correct-horse-12", "Ada Lovelace", "ada", "Pioneer");

        server.verify();
    }

    @Test
    void verifyEmailSendsTheToken() {
        server.expect(requestTo("http://localhost:8100/api/auth/verify-email"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {
                          "token": "ev1_token"
                        }
                        """, JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        client.verifyEmail("ev1_token");

        server.verify();
    }

    @Test
    void loginSendsCredentialsAndReadsTheTokens() {
        server.expect(requestTo("http://localhost:8100/api/auth/login"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {
                          "email": "ada@example.com",
                          "password": "correct-horse-12"
                        }
                        """, JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {
                          "accessToken": "jwt",
                          "expiresAt": "2026-01-01T00:10:00Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        var login = client.login("ada@example.com", "correct-horse-12");

        assertThat(login).usingRecursiveComparison()
                .isEqualTo(new SocialClient.LoginResponse("jwt", "2026-01-01T00:10:00Z"));
        server.verify();
    }

    @Test
    void createPostSendsTheBearerTokenAndBody() {
        server.expect(requestTo("http://localhost:8100/api/posts"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(content().json("""
                        {
                          "text": "hello",
                          "attachmentReceiptIds": []
                        }
                        """, JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {
                                  "id": "p1",
                                  "kind": "ORIGINAL",
                                  "text": "hello",
                                  "author": {
                                    "id": "u1",
                                    "handle": "ada",
                                    "username": "Ada Lovelace",
                                    "bio": "Pioneer"
                                  },
                                  "createdAt": "2026-01-01T00:00:00Z"
                                }
                                """));

        var post = client.createPost("test-token", "hello");

        var expectedAuthor = new SocialClient.UserResponse(
                "u1", "ada", "Ada Lovelace", "Pioneer", null, null);
        var expected = new SocialClient.PostResponse(
                "p1", "ORIGINAL", "hello", expectedAuthor,
                null, null, null, "2026-01-01T00:00:00Z", null);
        assertThat(post).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    @Test
    void getPostReadsThePost() {
        server.expect(requestTo("http://localhost:8100/api/posts/p1"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andRespond(withSuccess("""
                        {
                          "id": "p1",
                          "kind": "ORIGINAL",
                          "text": "hello",
                          "author": {
                            "id": "u1",
                            "handle": "ada",
                            "username": "Ada Lovelace",
                            "bio": null
                          },
                          "createdAt": "2026-01-01T00:00:00Z"
                        }
                        """, MediaType.APPLICATION_JSON));

        var post = client.getPost("test-token", "p1");

        var expectedAuthor = new SocialClient.UserResponse(
                "u1", "ada", "Ada Lovelace", null, null, null);
        var expected = new SocialClient.PostResponse(
                "p1", "ORIGINAL", "hello", expectedAuthor,
                null, null, null, "2026-01-01T00:00:00Z", null);
        assertThat(post).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    @Test
    void getUserReadsThePublicProfile() {
        server.expect(requestTo("http://localhost:8100/api/users/ada"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andRespond(withSuccess("""
                        {
                          "id": "u1",
                          "handle": "ada",
                          "username": "Ada Lovelace",
                          "bio": "Pioneer"
                        }
                        """, MediaType.APPLICATION_JSON));

        var user = client.getUser("test-token", "ada");

        var expected = new SocialClient.UserResponse(
                "u1", "ada", "Ada Lovelace", "Pioneer", null, null);
        assertThat(user).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    @Test
    void createUploadPermissionSendsPurposeAndFileFacts() {
        server.expect(requestTo("http://localhost:8100/api/upload-permissions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(content().json("""
                        {
                          "purpose": "POST_IMAGE",
                          "extension": "jpg",
                          "contentType": "image/jpeg"
                        }
                        """, JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {
                          "receiptId": "r1",
                          "uploadId": "11111111-1111-1111-1111-111111111111",
                          "permission": "up1_token",
                          "expiresAt": "2026-12-10T12:15:00Z",
                          "upload": {
                            "kind": "IMAGE",
                            "extension": "jpg",
                            "contentType": "image/jpeg",
                            "maxBytes": 25000000,
                            "incomingTransformation": "post-image-original",
                            "eagerTransformations": ["post-image-feed"],
                            "async": true
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        var issued = client.createUploadPermission("test-token", "POST_IMAGE", "jpg", "image/jpeg");

        var expected = new SocialClient.IssuedUploadPermission(
                "r1", "11111111-1111-1111-1111-111111111111", "up1_token", "2026-12-10T12:15:00Z",
                new SocialClient.UploadRequirements(
                        "IMAGE", "jpg", "image/jpeg", 25000000L,
                        "post-image-original", List.of("post-image-feed"), true));
        assertThat(issued).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    @Test
    void updateProfileSendsExplicitMediaActions() {
        server.expect(requestTo("http://localhost:8100/api/users/me/profile"))
                .andExpect(method(HttpMethod.PATCH))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(content().json("""
                        {
                          "username": "New Name",
                          "profilePicture": {
                            "action": "SET",
                            "receiptId": "r1"
                          },
                          "profileBanner": {
                            "action": "CLEAR",
                            "receiptId": null
                          }
                        }
                        """, JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {
                          "id": "u1",
                          "handle": "ada",
                          "username": "New Name",
                          "bio": null,
                          "profilePicture": {
                            "uploadId": "11111111-1111-1111-1111-111111111111",
                            "displayFormat": "IMAGE",
                            "original": {
                              "asset": {
                                "version": "123",
                                "deliveryProtocol": "IMAGE",
                                "contentType": "image/webp",
                                "extension": "webp",
                                "metadata": {
                                  "kind": "IMAGE",
                                  "width": 320,
                                  "height": 240,
                                  "durationMs": null
                                }
                              },
                              "sourceTransformation": null
                            },
                            "variants": []
                          },
                          "profileBanner": null
                        }
                        """, MediaType.APPLICATION_JSON));

        var updated = client.updateProfile("test-token", new SocialClient.UpdateProfileRequest(
                "New Name",
                new SocialClient.ProfileMediaChange("SET", "r1"),
                new SocialClient.ProfileMediaChange("CLEAR", null)));

        var expectedAsset = new SocialClient.MediaAssetResponse(
                "123", "IMAGE", "image/webp", "webp",
                new SocialClient.MediaMetadataResponse("IMAGE", 320, 240, null));
        var expectedPicture = new SocialClient.MediaAttachmentResponse(
                "11111111-1111-1111-1111-111111111111", "IMAGE",
                new SocialClient.OriginalMediaResponse(expectedAsset, null),
                List.of());
        var expected = new SocialClient.UserResponse(
                "u1", "ada", "New Name", null, expectedPicture, null);
        assertThat(updated).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }
}
