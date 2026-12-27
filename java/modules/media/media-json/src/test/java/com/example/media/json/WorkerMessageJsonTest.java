package com.example.media.json;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import com.example.media.contract.worker.CompletedImageOutput;
import com.example.media.contract.worker.CompletedVideoOutput;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.PlannedImageOutput;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The worker messages travel over JSON between the API and the workers.
 * These tests are the wire-shape lock.
 */
class WorkerMessageJsonTest {

    ObjectMapper objectMapper = MediaJson.create();

    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");
    private static final UploadId UPLOAD_ID =
            new UploadId(UUID.fromString("11111111-1111-1111-1111-111111111111"));

    private final UploadJobContext job = new UploadJobContext(
            UPLOAD_ID,
            AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.IMAGE, "image/jpeg", "jpg", "original.jpg", 42),
            List.of(),
            null,
            UploadVisibility.PUBLIC,
            false);

    /**
     * The upload id is a plain UUID string on the wire (never an object wrapping the value), and
     * the job context carries the final shape: the upload id, the original asset id, and the
     * original-file descriptor, with no upload key and no permission id.
     */
    @Test
    void theJobContextKeepsTheFinalWireShape() {
        var json = objectMapper.writeValueAsString(new ImageTransformResult(job, List.of(), null));

        assertThat(json)
                .contains("\"uploadId\":\"" + UPLOAD_ID.value() + "\"")
                .contains("\"originalFile\":{")
                .contains("\"deliveryProtocol\":\"IMAGE\"")
                .contains("\"extension\":\"jpg\"")
                .contains("\"entryPoint\":\"original.jpg\"")
                .doesNotContain("uploadKey")
                .doesNotContain("uploadPermissionId");
        assertThat(objectMapper.readValue(json, ImageTransformResult.class).job()).isEqualTo(job);
    }

    @Test
    void commandRoundTrip() {
        var command = new ImageTransformCommand(
                job,
                new ObjectRef("eu-west", "uploads", "3f2b/original_jpg"),
                List.of(
                        new PlannedImageOutput(
                                null,
                                PLACEMENT,
                                new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50))
                        ),
                        new PlannedImageOutput(
                                "profile",
                                PLACEMENT,
                                new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(100))
                        )
                )
        );

        var json = objectMapper.writeValueAsString(command);

        assertThat(json).contains("\"transformationName\":\"profile\"");
        assertThat(objectMapper.readValue(json, ImageTransformCommand.class)).isEqualTo(command);
    }

    @Test
    void resultRoundTrip() {
        var outputId = AssetId.generate();
        var result = new ImageTransformResult(
                job,
                List.of(new CompletedImageOutput(
                        outputId,
                        PLACEMENT.prefixOf(outputId),
                        "original_webp",
                        List.of("original_webp"),
                        1234,
                        "image/webp",
                        new ImageMetadata(100, 50)
                )),
                new ImageMetadata(400, 300)
        );

        var json = objectMapper.writeValueAsString(result);

        assertThat(objectMapper.readValue(json, ImageTransformResult.class)).isEqualTo(result);
    }

    @Test
    void resultWithoutSourceMetadataRoundTrips() {
        var result = new ImageTransformResult(job, List.of(), null);

        var json = objectMapper.writeValueAsString(result);

        assertThat(objectMapper.readValue(json, ImageTransformResult.class)).isEqualTo(result);
    }

    /** The video command travels in the same shape as the image one; only the spec type differs. */
    @Test
    void videoCommandRoundTrip() {
        var command = new VideoTransformCommand(
                job,
                new ObjectRef("eu-west", "uploads", "3f2b/original_mp4"),
                List.of(
                        new PlannedVideoOutput(null, PLACEMENT, mp4()),
                        new PlannedVideoOutput("preview", PLACEMENT, hls())));

        var json = objectMapper.writeValueAsString(command);

        assertThat(json).contains("\"type\":\"video\"");
        assertThat(json).contains("\"transformationName\":\"preview\"");
        assertThat(objectMapper.readValue(json, VideoTransformCommand.class)).isEqualTo(command);
    }

    @Test
    void videoResultRoundTrip() {
        var outputId = AssetId.generate();
        var result = new VideoTransformResult(
                job,
                List.of(new CompletedVideoOutput(
                        outputId,
                        PLACEMENT.prefixOf(outputId),
                        "master.m3u8",
                        List.of("master.m3u8", "var-0/index.m3u8"),
                        1234,
                        "application/vnd.apple.mpegurl",
                        new VideoMetadata(320, 240, 10_000)
                )),
                new VideoMetadata(320, 240, 10_000));

        var json = objectMapper.writeValueAsString(result);

        assertThat(objectMapper.readValue(json, VideoTransformResult.class)).isEqualTo(result);
    }

    /**
     * The incoming flag is part of the shape the API and the workers already exchange (the record's
     * {@code isIncoming()} accessor is serialized as a boolean property). It is read-only on the
     * wire, so it must stay exactly as it is: both kinds derive it from a null transformation name
     * and no consumer sets it.
     */
    @Test
    void theIncomingFlagStaysPartOfTheWireShape() {
        var incoming = objectMapper.writeValueAsString(new PlannedImageOutput(
                null,
                PLACEMENT,
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50))));
        var named = objectMapper.writeValueAsString(new PlannedImageOutput(
                "profile",
                PLACEMENT,
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50))));

        assertThat(incoming).contains("\"incoming\":true");
        assertThat(named).contains("\"incoming\":false");
    }

    private static VideoTransformationSpec mp4() {
        return new VideoTransformationSpec(VideoEncoding.Mp4.builder()
                .video(VideoEncoding.VideoSettings.h264())
                .audio(VideoEncoding.AudioSettings.aac())
                .build());
    }

    private static VideoTransformationSpec hls() {
        return new VideoTransformationSpec(VideoEncoding.Hls.builder()
                .video(VideoEncoding.VideoSettings.h264())
                .audio(VideoEncoding.AudioSettings.aac())
                .segmentSeconds(2)
                .tracks(List.of(VideoEncoding.Hls.HlsTrack.builder()
                        .name("single")
                        .videoBitrate(800_000)
                        .build()))
                .build());
    }
}