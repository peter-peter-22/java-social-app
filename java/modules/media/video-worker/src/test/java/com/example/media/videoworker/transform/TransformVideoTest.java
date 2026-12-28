package com.example.media.videoworker.transform;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import com.example.media.contract.worker.WorkerMedia;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.worker.TransformMedia;
import com.example.media.worker.spring.TransformObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The video use case maps the shared algorithm's neutral output to the contract's video records:
 * the asset identity, the entry point, the content type of the encoding, and the metadata. The
 * algorithm itself is locked by {@code TransformMediaTest} in {@code media-worker-core}; the real
 * ffmpeg behavior by {@code VideoProcessorTest}.
 */
class TransformVideoTest {

    private static final UploadJobContext JOB = new UploadJobContext(UploadId.generate(), AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.VIDEO, "image/jpeg", "jpg", "original.jpg", 42),
            List.of(), null, UploadVisibility.PUBLIC, false);
    private static final ObjectRef SOURCE = new ObjectRef("eu-west", "uploads", "3f2b/original_mp4");
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");
    private static final VideoTransformationSpec MP4 =
            new VideoTransformationSpec(VideoEncoding.Mp4.builder()
                    .video(VideoEncoding.VideoSettings.h264())
                    .audio(VideoEncoding.AudioSettings.aac())
                    .build());

    private final TransformVideo useCase = new TransformVideo(
            new TransformMedia(mock(ObjectStore.class), "video-worker-test"),
            new FakeVideoProcessing(),
            new TransformObserver(
                    ObservationRegistry.NOOP, new SimpleMeterRegistry(), WorkerMedia.VIDEO));

    @Test
    void mapsTheSharedOutcomeToTheVideoResult() {
        var command = new VideoTransformCommand(
                JOB, SOURCE, List.of(new PlannedVideoOutput(null, PLACEMENT, MP4)));

        var result = useCase.transform(command);

        assertThat(result.job()).isEqualTo(JOB);
        assertThat(result.sourceMetadata()).isEqualTo(new VideoMetadata(320, 240, 10_000));
        assertThat(result.outputs()).hasSize(1);

        var output = result.outputs().getFirst();
        assertThat(output.prefix()).isEqualTo(PLACEMENT.prefixOf(output.assetId()));
        assertThat(output.entryPoint()).isEqualTo("result.mp4");
        assertThat(output.objects()).containsExactly("result.mp4");
        assertThat(output.contentType()).isEqualTo("video/mp4");
        assertThat(output.bytes()).isEqualTo(3);
        assertThat(output.metadata()).isEqualTo(new VideoMetadata(320, 240, 5_000));
    }

    /** The in-memory stand-in for ffmpeg: writes one encoded file per output. */
    @NullMarked
    private static final class FakeVideoProcessing implements VideoProcessing {

        @Override
        public VideoMetadata readMetadata(Path file) {
            return new VideoMetadata(320, 240, 10_000);
        }

        @Override
        public ProcessedFile<VideoMetadata> process(
                Path source, Path outputDir, VideoTransformationSpec spec) {
            var entryPoint = outputDir.resolve("result.mp4");
            try {
                Files.write(entryPoint, new byte[3]);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new ProcessedFile<>(entryPoint, new VideoMetadata(320, 240, 5_000));
        }
    }
}
