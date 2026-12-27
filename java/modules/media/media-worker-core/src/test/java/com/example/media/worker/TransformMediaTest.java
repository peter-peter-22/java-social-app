package com.example.media.worker;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.object.ObjectAlreadyExistsException;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.PlannedImageOutput;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.WorkerBusyException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The shared algorithm downloads the source, transforms it per planned output, uploads the produced
 * files under fresh prefixes to the staging placement, and reports them in the command's order. The
 * processing is an in-memory fake: the real libvips and ffmpeg behavior is locked by each worker's
 * {@code integrationTest} suite.
 */
class TransformMediaTest {

    private final ObjectStore objectStore = mock();
    private final FakeMediaProcessing processing = new FakeMediaProcessing();
    private final TransformMedia transformMedia = new TransformMedia(objectStore, "media-worker-test");

    private static final UploadJobContext JOB = new UploadJobContext(UploadId.generate(), AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.IMAGE, "image/jpeg", "jpg", "original.jpg", 42),
            List.of(), null, UploadVisibility.PUBLIC, false);
    private static final ObjectRef SOURCE = new ObjectRef("eu-west", "staging", "3f2b/original_jpg");
    private static final AssetPlacement STAGING = new AssetPlacement("eu-west", "staging");
    private static final ImageTransformationSpec WEBP_50 =
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(50));
    private static final ImageTransformationSpec JPEG_80 =
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Jpeg(80));

    @Test
    void downloadsTransformsAndUploadsUnderThePlacementWithFreshAssetIds() {
        var incoming = plannedOutput(null, WEBP_50);
        var eager = plannedOutput("profile", JPEG_80);
        var command = new ImageTransformCommand(JOB, SOURCE, List.of(incoming, eager));

        var outcome = transformMedia.transform(command, processing);

        verify(objectStore).download(eq(SOURCE), any());
        assertThat(outcome.outputs()).hasSize(2);
        assertThat(outcome.sourceMetadata()).isEqualTo(new ImageMetadata(400, 300));

        // the outputs are reported in the command's order: the incoming result first
        var incomingResult = outcome.outputs().getFirst();
        assertThat(incomingResult.assetId()).isNotNull();
        assertThat(incomingResult.prefix()).isEqualTo(STAGING.prefixOf(incomingResult.assetId()));
        assertThat(incomingResult.entryPoint()).isEqualTo("default.webp");
        assertThat(incomingResult.objects()).containsExactly("default.webp");
        assertThat(incomingResult.bytes()).isEqualTo(3);
        assertThat(incomingResult.contentType()).isEqualTo("image/webp");
        verify(objectStore).put(
                eq(incomingResult.prefix().resolve("default.webp")),
                any(Path.class),
                eq("image/webp"));

        var eagerResult = outcome.outputs().get(1);
        assertThat(eagerResult.entryPoint()).isEqualTo("default.jpg");
        assertThat(eagerResult.objects()).containsExactly("default.jpg");
        assertThat(eagerResult.bytes()).isEqualTo(3);
        assertThat(eagerResult.contentType()).isEqualTo("image/jpeg");
        verify(objectStore).put(
                eq(eagerResult.prefix().resolve("default.jpg")),
                any(Path.class),
                eq("image/jpeg"));
    }

    /** A multi-file output must not label its initialization and media fragments as playlists. */
    @Test
    void uploadsHlsObjectsWithTheirOwnTypesButReportsTheEntryPointType() {
        var spec = new VideoTransformationSpec(new VideoEncoding.Hls(
                VideoEncoding.VideoSettings.h264(), VideoEncoding.AudioSettings.aac(), 2,
                List.of(new VideoEncoding.Hls.HlsTrack("single", null, null, null, 500_000, null))));
        var paths = List.of("master.m3u8", "var-single/index.m3u8", "var-single/init_0.mp4",
                "var-single/segment-0.m4s", "var-single/unknown.bin");
        var metadata = new VideoMetadata(320, 240, 1000);
        var hlsProcessing = new MediaProcessing<VideoTransformationSpec, VideoMetadata>() {
            @Override
            public VideoMetadata readMetadata(Path file) {
                return metadata;
            }

            @Override
            public ProcessedFile<VideoMetadata> process(Path source, Path outputDir, VideoTransformationSpec ignored) {
                try {
                    for (var path : paths) {
                        var file = outputDir.resolve(path);
                        Files.createDirectories(file.getParent());
                        Files.write(file, new byte[3]);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return new ProcessedFile<>(outputDir.resolve("master.m3u8"), metadata);
            }
        };
        var command = new VideoTransformCommand(JOB, SOURCE,
                List.of(new PlannedVideoOutput("hls", STAGING, spec)));

        var output = transformMedia.transform(command, hlsProcessing).outputs().getFirst();

        assertThat(output.contentType()).isEqualTo("application/vnd.apple.mpegurl");
        assertThat(output.objects()).containsExactlyInAnyOrderElementsOf(paths);
        assertThat(output.bytes()).isEqualTo(15);
        var types = List.of("application/vnd.apple.mpegurl", "application/vnd.apple.mpegurl",
                "video/mp4", "video/iso.segment", "application/octet-stream");
        for (int i = 0; i < paths.size(); i++)
            verify(objectStore).put(eq(output.prefix().resolve(paths.get(i))), any(Path.class),
                    eq(types.get(i)));
    }

    /** The overwrite regression: retrying a command must never reuse an object key. */
    @Test
    void aRetriedCommandGetsFreshObjectKeys() {
        var command = new ImageTransformCommand(JOB, SOURCE, List.of(plannedOutput(null, WEBP_50)));

        var first = transformMedia.transform(command, processing);
        var second = transformMedia.transform(command, processing);

        assertThat(first.outputs().getFirst().assetId())
                .isNotEqualTo(second.outputs().getFirst().assetId());
        assertThat(first.outputs().getFirst().prefix())
                .isNotEqualTo(second.outputs().getFirst().prefix());

        var refs = ArgumentCaptor.forClass(ObjectRef.class);
        verify(objectStore, times(2)).put(
                refs.capture(), any(Path.class), eq("image/webp"));
        assertThat(refs.getAllValues()).doesNotHaveDuplicates();
    }

    /**
     * A staging collision (the conditional write refuses an existing key) allocates a fresh asset
     * id and retries the output; the colliding prefix is never reported.
     */
    @Test
    void aStagingCollisionAllocatesAFreshAssetId() {
        var command = new ImageTransformCommand(JOB, SOURCE, List.of(plannedOutput(null, WEBP_50)));
        doThrow(new ObjectAlreadyExistsException("staging key exists"))
                .doNothing()
                .when(objectStore).put(any(ObjectRef.class), any(Path.class), anyString());

        var outcome = transformMedia.transform(command, processing);

        var refs = ArgumentCaptor.forClass(ObjectRef.class);
        verify(objectStore, times(2)).put(refs.capture(), any(Path.class), anyString());
        assertThat(refs.getAllValues()).hasSize(2);
        assertThat(refs.getAllValues()).doesNotHaveDuplicates();
        var output = outcome.outputs().getFirst();
        assertThat(output.prefix()).isEqualTo(STAGING.prefixOf(output.assetId()));
        assertThat(output.prefix().resolve(output.entryPoint()))
                .isEqualTo(refs.getAllValues().getLast());
    }

    @Test
    void deletesTheWorkDirectoryWhenTheRunEnds() {
        var command = new ImageTransformCommand(JOB, SOURCE, List.of(plannedOutput(null, WEBP_50)));

        transformMedia.transform(command, processing);

        assertThat(processing.lastOutputDir.get()).isNotNull();
        assertThat(Files.exists(processing.lastOutputDir.get().getParent())).isFalse();
    }

    @Test
    void aFailedTransformUploadsNothingAndCleansUp() {
        var command = new ImageTransformCommand(JOB, SOURCE, List.of(plannedOutput(null, WEBP_50)));
        processing.fail.set(true);

        assertThatThrownBy(() -> transformMedia.transform(command, processing))
                .isInstanceOf(IllegalStateException.class);

        verify(objectStore, never()).put(any(), any(), any());
        assertThat(Files.exists(processing.lastOutputDir.get().getParent())).isFalse();
    }

    /** The entry-point guard: a file whose extension does not match the encoding must fail fast. */
    @Test
    void mismatchedEntryPointContentTypeUploadsNothingAndCleansUp() {
        var lastOutputDir = new AtomicReference<Path>();
        MediaProcessing<ImageTransformationSpec, ImageMetadata> mismatchedProcessing =
                new MediaProcessing<>() {
                    @Override
                    public ImageMetadata readMetadata(Path file) {
                        return new ImageMetadata(400, 300);
                    }

                    @Override
                    public MediaProcessing.ProcessedFile<ImageMetadata> process(
                            Path source, Path outputDir, ImageTransformationSpec spec) {
                        lastOutputDir.set(outputDir);
                        // WEBP_50 expects "image/webp" but "default.jpg" resolves to "image/jpeg".
                        var entryPoint = outputDir.resolve("default.jpg");
                        try {
                            Files.write(entryPoint, new byte[3]);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                        return new MediaProcessing.ProcessedFile<>(entryPoint, new ImageMetadata(10, 10));
                    }
                };
        var command = new ImageTransformCommand(JOB, SOURCE, List.of(plannedOutput(null, WEBP_50)));

        assertThatThrownBy(() -> transformMedia.transform(command, mismatchedProcessing))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("default.jpg")
                .hasMessageContaining("image/jpeg")
                .hasMessageContaining("image/webp");

        verify(objectStore, never()).put(any(), any(), any());
        assertThat(lastOutputDir.get()).isNotNull();
        assertThat(Files.exists(lastOutputDir.get().getParent())).isFalse();
    }

    @Test
    void rejectsWhenAllTransformSlotsAreBusy() throws Exception {
        var limiter = new TransformMedia(objectStore, "limited-worker", 1, Duration.ofMillis(100));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        MediaProcessing<ImageTransformationSpec, ImageMetadata> blocking =
                new MediaProcessing<>() {
                    @Override
                    public ImageMetadata readMetadata(Path file) {
                        return new ImageMetadata(400, 300);
                    }

                    @Override
                    public ProcessedFile<ImageMetadata> process(
                            Path source, Path outputDir, ImageTransformationSpec spec) {
                        started.countDown();
                        try {
                            assertThat(release.await(2, TimeUnit.SECONDS)).isTrue();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException("interrupted blocking transform", e);
                        }
                        var entryPoint = outputDir.resolve("default.webp");
                        try {
                            Files.write(entryPoint, new byte[3]);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                        return new ProcessedFile<>(entryPoint, new ImageMetadata(10, 10));
                    }
                };
        var command = new ImageTransformCommand(JOB, SOURCE, List.of(plannedOutput(null, WEBP_50)));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> limiter.transform(command, blocking));
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> limiter.transform(command, blocking))
                    .isInstanceOf(WorkerBusyException.class)
                    .hasMessageContaining("no free transform slot");

            release.countDown();
            assertThat(first.get(2, TimeUnit.SECONDS).outputs()).hasSize(1);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private static PlannedImageOutput plannedOutput(String transformationName, ImageTransformationSpec spec) {
        return new PlannedImageOutput(transformationName, STAGING, spec);
    }

    /** The in-memory stand-in for a native processing adapter: writes one encoded file per output. */
    @NullMarked
    private static final class FakeMediaProcessing
            implements MediaProcessing<ImageTransformationSpec, ImageMetadata> {
        final AtomicReference<@Nullable Path> lastOutputDir = new AtomicReference<>();
        final AtomicBoolean fail = new AtomicBoolean(false);

        @Override
        public ImageMetadata readMetadata(Path file) {
            return new ImageMetadata(400, 300);
        }

        @Override
        public ProcessedFile<ImageMetadata> process(
                Path source, Path outputDir, ImageTransformationSpec spec) {
            lastOutputDir.set(outputDir);
            if (fail.get())
                throw new IllegalStateException("boom");
            var entryPoint = outputDir.resolve(
                    spec.encoding() instanceof ImageEncoding.Jpeg ? "default.jpg" : "default.webp");
            try {
                Files.write(entryPoint, new byte[3]);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new ProcessedFile<>(entryPoint, new ImageMetadata(10, 10));
        }
    }
}
