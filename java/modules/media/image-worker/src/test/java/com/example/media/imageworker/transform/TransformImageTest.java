package com.example.media.imageworker.transform;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import com.example.media.contract.worker.WorkerMedia;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.PlannedImageOutput;
import com.example.media.worker.MediaProcessing;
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
 * The image use case maps the shared algorithm's neutral output to the contract's image records: the
 * asset identity, the entry point, the content type of the encoding, and the metadata. The algorithm
 * itself is locked by {@code TransformMediaTest} in {@code media-worker-core}; the real libvips
 * behavior by {@code ImageProcessorTest}.
 */
class TransformImageTest {

    private static final UploadJobContext JOB = new UploadJobContext(UploadId.generate(), AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.IMAGE, "image/jpeg", "jpg", "original.jpg", 42),
            List.of(), null, UploadVisibility.PUBLIC, false);
    private static final ObjectRef SOURCE = new ObjectRef("eu-west", "uploads", "3f2b/original_jpg");
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");
    private static final ImageTransformationSpec WEBP_50 =
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50));

    private final TransformImage useCase = new TransformImage(
            new TransformMedia(mock(ObjectStore.class), "image-worker-test"),
            new FakeImageProcessing(),
            new TransformObserver(
                    ObservationRegistry.NOOP, new SimpleMeterRegistry(), WorkerMedia.IMAGE));

    @Test
    void mapsTheSharedOutcomeToTheImageResult() {
        var command = new ImageTransformCommand(
                JOB, SOURCE, List.of(new PlannedImageOutput(null, PLACEMENT, WEBP_50)));

        var result = useCase.transform(command);

        assertThat(result.job()).isEqualTo(JOB);
        assertThat(result.sourceMetadata()).isEqualTo(new ImageMetadata(400, 300));
        assertThat(result.outputs()).hasSize(1);

        var output = result.outputs().getFirst();
        assertThat(output.prefix()).isEqualTo(PLACEMENT.prefixOf(output.assetId()));
        assertThat(output.entryPoint()).isEqualTo("default.webp");
        assertThat(output.objects()).containsExactly("default.webp");
        assertThat(output.contentType()).isEqualTo("image/webp");
        assertThat(output.bytes()).isEqualTo(3);
        assertThat(output.metadata()).isEqualTo(new ImageMetadata(10, 10));
    }

    /** The in-memory stand-in for libvips: writes one encoded file per output. */
    @NullMarked
    private static final class FakeImageProcessing implements ImageProcessing {

        @Override
        public ImageMetadata readMetadata(Path file) {
            return new ImageMetadata(400, 300);
        }

        @Override
        public ProcessedFile<ImageMetadata> process(
                Path source, Path outputDir, ImageTransformationSpec spec) {
            var entryPoint = outputDir.resolve("default.webp");
            try {
                Files.write(entryPoint, new byte[3]);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new ProcessedFile<>(entryPoint, new ImageMetadata(10, 10));
        }
    }
}
