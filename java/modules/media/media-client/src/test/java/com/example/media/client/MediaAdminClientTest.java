package com.example.media.client;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.manifest.ManifestAsset;
import com.example.media.contract.manifest.ManifestOriginal;
import com.example.media.contract.manifest.ManifestVariant;
import com.example.media.contract.manifest.UploadManifest;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/**
 * The admin facade speaks the admin endpoints over HTTP: the transformation definition is posted in
 * the shared media JSON shape with the admin key header, and the registered transformation is read
 * from the response. Error answers propagate to the caller.
 */
class MediaAdminClientTest {

    private static final ImageTransformationSpec WEBP_50 =
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50));

    private static final UUID UPLOAD_UUID = UUID.fromString("6c8c5f1e-5d0b-4f6a-9a3e-8b2f7d1a4c11");
    private static final UploadId UPLOAD_ID = new UploadId(UPLOAD_UUID);
    private static final UploadId DOWNLOAD_UPLOAD_ID =
            new UploadId(UUID.fromString("11111111-1111-1111-1111-111111111111"));

    private final RestClient.Builder restClientBuilder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
    private final MediaAdminClient client =
            new MediaAdminClient(restClientBuilder, "http://api.test", "test-key");

    @Test
    void registersATransformation() {
        server.expect(requestTo("http://api.test/api/admin/transformation"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Admin-Key", "test-key"))
                .andExpect(content().json("""
                        {
                          "name": "optimize",
                          "spec": {
                            "type": "image",
                            "encoding": {
                              "type": "webp",
                              "quality": 50
                            }
                          }
                        }
                        """, JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {
                          "name": "optimize",
                          "spec": {
                            "type": "image",
                            "encoding": {
                              "type": "webp",
                              "quality": 50
                            }
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        var registered = client.registerTransformation("optimize", WEBP_50);

        var expected = new MediaAdminClient.RegisteredTransformation("optimize", WEBP_50);
        assertThat(registered).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    @Test
    void createsAnUploadPermission() {
        server.expect(requestTo("http://api.test/api/admin/upload-permission"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Admin-Key", "test-key"))
                .andExpect(content().json("""
                        {
                          "extension": "jpg",
                          "contentType": "image/jpeg",
                          "maxBytes": 10485760,
                          "eagerTransformations": ["profile", "thumb"],
                          "incomingTransformation": "optimize",
                          "visibility": "PRIVATE",
                          "expiresInSeconds": 600,
                          "maxUses": 1,
                          "webhookEnabled": false
                        }
                        """, JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {
                          "uploadId": "6c8c5f1e-5d0b-4f6a-9a3e-8b2f7d1a4c11",
                          "permission": "up3_token",
                          "expiresAt": "2026-11-25T12:10:00Z",
                          "maxUses": 1
                        }
                        """, MediaType.APPLICATION_JSON));

        var issued = client.createUploadPermission(new MediaAdminClient.NewUploadPermission(
                "jpg", "image/jpeg", 10485760L, List.of("profile", "thumb"), "optimize",
                UploadVisibility.PRIVATE, 600L, 1));

        var expected = new MediaAdminClient.IssuedUploadPermission(
                UPLOAD_ID,
                "up3_token",
                Instant.parse("2026-11-25T12:10:00Z"),
                1);
        assertThat(issued).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    @Test
    void readsAFinalizedUploadManifest() {
        server.expect(requestTo("http://api.test/api/admin/upload/6c8c5f1e-5d0b-4f6a-9a3e-8b2f7d1a4c11/manifest"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Admin-Key", "test-key"))
                .andRespond(withSuccess("""
                        {
                          "uploadId":"6c8c5f1e-5d0b-4f6a-9a3e-8b2f7d1a4c11",
                          "visibility":"PUBLIC",
                          "original":{
                            "asset":{
                              "version":"1790000000123",
                              "deliveryProtocol":"IMAGE",
                              "contentType":"image/webp",
                              "extension":"webp",
                              "image":{"width":1200,"height":800},
                              "video":null
                            },
                            "sourceTransformationName":"post-image-original",
                            "sourceTransformationVersionId":"11111111-1111-1111-1111-111111111111"
                          },
                          "variants":[{
                            "transformationName":"post-image-thumb",
                            "transformationVersionId":"22222222-2222-2222-2222-222222222222",
                            "asset":{
                              "version":"1790000000124",
                              "deliveryProtocol":"IMAGE",
                              "contentType":"image/webp",
                              "extension":"webp",
                              "image":{"width":320,"height":240},
                              "video":null
                            }
                          }]
                        }
                        """, MediaType.APPLICATION_JSON));

        var manifest = client.readUploadManifest(UPLOAD_ID);

        var originalAsset = new ManifestAsset(
                "1790000000123",
                AssetDeliveryProtocol.IMAGE,
                "image/webp",
                "webp",
                new ImageMetadata(1200, 800),
                null);
        var variantAsset = new ManifestAsset(
                "1790000000124",
                AssetDeliveryProtocol.IMAGE,
                "image/webp",
                "webp",
                new ImageMetadata(320, 240),
                null);
        var expected = new UploadManifest(
                UPLOAD_ID,
                UploadVisibility.PUBLIC,
                new ManifestOriginal(
                        originalAsset,
                        "post-image-original",
                        "11111111-1111-1111-1111-111111111111"),
                List.of(new ManifestVariant(
                        "post-image-thumb",
                        "22222222-2222-2222-2222-222222222222",
                        variantAsset)));
        assertThat(manifest).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    @Test
    void createsADownloadPermission() {
        server.expect(requestTo("http://api.test/api/admin/download-permission"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Admin-Key", "test-key"))
                .andExpect(content().json("""
                        {
                          "uploadId": "11111111-1111-1111-1111-111111111111",
                          "transformation": null,
                          "expiresInSeconds": 900
                        }
                        """, JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {
                          "uploadId": "11111111-1111-1111-1111-111111111111",
                          "version": "1790000000123",
                          "expiresAt": "2026-11-25T12:15:00Z",
                          "expires": 1790000000,
                          "signature": "sig",
                          "keyId": "k1"
                        }
                        """, MediaType.APPLICATION_JSON));

        var issued = client.createDownloadPermission(
                new MediaAdminClient.NewDownloadPermission(DOWNLOAD_UPLOAD_ID, null, 900L));

        var expected = new MediaAdminClient.IssuedDownloadPermission(
                DOWNLOAD_UPLOAD_ID,
                "1790000000123",
                Instant.parse("2026-11-25T12:15:00Z"),
                1790000000L,
                "sig",
                "k1");
        assertThat(issued).usingRecursiveComparison().isEqualTo(expected);
        server.verify();
    }

    @Test
    void deletesAnUpload() {
        server.expect(requestTo("http://api.test/api/admin/upload/6c8c5f1e-5d0b-4f6a-9a3e-8b2f7d1a4c11"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("X-Admin-Key", "test-key"))
                .andRespond(withNoContent());

        client.deleteUpload(UPLOAD_ID);

        server.verify();
    }

    @Test
    void deleteUploadIfPresentTreatsMissingUploadAsAlreadyGone() {
        server.expect(requestTo("http://api.test/api/admin/upload/6c8c5f1e-5d0b-4f6a-9a3e-8b2f7d1a4c11"))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("X-Admin-Key", "test-key"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.NOT_FOUND));

        client.deleteUploadIfPresent(UPLOAD_ID);

        server.verify();
    }

    @Test
    void anErrorAnswerIsThrownToTheCaller() {
        server.expect(requestTo("http://api.test/api/admin/transformation"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> client.registerTransformation("optimize", WEBP_50))
                .isInstanceOf(RestClientResponseException.class);
        server.verify();
    }
}
