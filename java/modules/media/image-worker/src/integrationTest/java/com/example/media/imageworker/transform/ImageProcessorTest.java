package com.example.media.imageworker.transform;

import app.photofox.vipsffm.VImage;
import app.photofox.vipsffm.Vips;
import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.GpsDirectory;
import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.transformation.AspectRatio;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.LimitResolution;
import com.example.media.contract.worker.FailureClassifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.within;

/**
 * The transformation output lock: the real libvips processing against generated fixture images.
 * The assertions are structural — dimensions of crop and pad, resolution limits, encoding
 * round-trips, sampled pixel regions — not byte-exact goldens, because the output bytes drift with
 * the libvips version. Every output is copied to {@code build/reports/transformations/} for visual
 * inspection, which revives the removed docker test's purpose with automatic assertions.
 *
 * <p>libvips is loaded through the foreign function API, so this suite must run where libvips is
 * installed: {@code deployment/test-transformations.bash} runs it in the JDK + libvips development
 * image. It is not part of the normal unit-test run.</p>
 */
class ImageProcessorTest {

    private final ImageProcessor processor = new ImageProcessor();

    @TempDir
    Path tempDir;

    private final Path reportDir = Path.of("build", "reports", "transformations");

    private static final ImageTransformationSpec JPEG_95 =
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Jpeg(95));

    private static final ImageTransformationSpec WEBP_90 =
            new ImageTransformationSpec(null, null, null, new ImageEncoding.Webp(90));

    @Test
    void readMetadataReportsTheDimensionsOfTheSource() throws IOException {
        var source = solidJpeg("source", 40, 20, Color.RED);

        var metadata = processor.readMetadata(source);

        assertThat(metadata).isEqualTo(new ImageMetadata(40, 20));
    }

    @Test
    void appliesOrientationBeforeEncodingAndStripsExifAndGps() throws Exception {
        var source = classpathImage("gps-orientation.jpg");
        var sourceMetadata = ImageMetadataReader.readMetadata(source.toFile());
        assertThat(sourceMetadata.getDirectoriesOfType(GpsDirectory.class))
                .as("the fixture must contain GPS data so the regression is meaningful")
                .isNotEmpty();

        var readMetadata = processor.readMetadata(source);
        var processed = transform("gps-orientation", source, JPEG_95);

        // The fixture is stored 4032x2268 with EXIF orientation RightTop; autorot makes it upright.
        assertThat(readMetadata).isEqualTo(new ImageMetadata(2268, 4032));
        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(2268, 4032));
        var outputMetadata = ImageMetadataReader.readMetadata(processed.entryPoint().toFile());
        assertThat(outputMetadata.getDirectoriesOfType(GpsDirectory.class)).isEmpty();
        assertThat(outputMetadata.getDirectoriesOfType(ExifIFD0Directory.class)).isEmpty();
    }

    /** One real decoded input per supported format; the output matrix is covered separately. */
    @ParameterizedTest
    @ValueSource(strings = {"jpg", "png", "webp"})
    void everySupportedInputFormatCanBeTransformed(String extension) throws IOException {
        var source = sourceInFormat(extension);

        var processed = transform("input-" + extension, source, WEBP_90);

        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(40, 20));
        assertDecodesAsWebp(processed.entryPoint(), new ImageMetadata(40, 20));
    }

    @Test
    void anUnsupportedButDecodableInputFormatIsUnrecoverable() throws IOException {
        var source = sourceInFormat("tiff");

        var failure = catchThrowable(() -> processor.readMetadata(source));

        assertThat(failure).isInstanceOf(InvalidImageException.class);
        assertThat(FailureClassifier.isRecoverable(failure)).isFalse();
    }

    @Test
    void anUnreadableInputIsUnrecoverable() throws IOException {
        var source = tempDir.resolve("corrupt.bin");
        Files.write(source, new byte[]{1, 2, 3});

        var failure = catchThrowable(() -> processor.readMetadata(source));

        assertThat(failure).isInstanceOf(InvalidImageException.class);
        assertThat(FailureClassifier.isRecoverable(failure)).isFalse();
    }

    @Test
    void jpegOutputIsNamedDefaultJpegAndKeepsTheDimensions() throws IOException {
        var source = solidJpeg("source", 40, 20, Color.RED);

        var processed = transform("jpeg-encoding", source, JPEG_95);

        assertThat(processed.entryPoint().getFileName().toString()).isEqualTo("default.jpg");
        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(40, 20));
        assertDecodesAsJpeg(processed.entryPoint(), new ImageMetadata(40, 20));
        // the independent JDK decoder cross-checks the vips encoding
        var decoded = ImageIO.read(processed.entryPoint().toFile());
        assertThat(decoded.getWidth()).isEqualTo(40);
        assertThat(decoded.getHeight()).isEqualTo(20);
    }

    @Test
    void webpOutputIsNamedDefaultWebpAndKeepsTheDimensions() throws IOException {
        var source = solidJpeg("source", 40, 20, Color.RED);

        var processed = transform("webp-encoding", source, WEBP_90);

        assertThat(processed.entryPoint().getFileName().toString()).isEqualTo("default.webp");
        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(40, 20));
        assertDecodesAsWebp(processed.entryPoint(), new ImageMetadata(40, 20));
    }

    /** FILL crops around the center: the 40x20 source keeps a centered 20x20 window. */
    @Test
    void fillCropsTheSourceCenteredToTheRatio() throws IOException {
        var source = splitJpeg("source", 40, 20, Color.RED, Color.BLUE);
        var spec = new ImageTransformationSpec(
                null, null, new AspectRatio(1, 1, AspectRatio.Mode.FILL), JPEG_95.encoding());

        var processed = transform("fill-crop", source, spec);

        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(20, 20));
        var decoded = ImageIO.read(processed.entryPoint().toFile());
        // the crop window is source x=[10,30): the left of the output is red, the right is blue
        assertPixel(decoded.getRGB(3, 10), Color.RED);
        assertPixel(decoded.getRGB(16, 10), Color.BLUE);
    }

    /** CONTAIN pads with black: the 40x20 source becomes 40x40 with black bars top and bottom. */
    @Test
    void containPadsTheSourceWithBlackToTheRatio() throws IOException {
        var source = solidJpeg("source", 40, 20, Color.RED);
        var spec = new ImageTransformationSpec(
                null, null, new AspectRatio(1, 1, AspectRatio.Mode.CONTAIN), JPEG_95.encoding());

        var processed = transform("contain-pad", source, spec);

        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(40, 40));
        var decoded = ImageIO.read(processed.entryPoint().toFile());
        assertPixel(decoded.getRGB(1, 1), Color.BLACK);
        assertPixel(decoded.getRGB(20, 20), Color.RED);
    }

    @Test
    void limitWidthScalesDownKeepingTheAspectRatio() throws IOException {
        var source = solidJpeg("source", 40, 20, Color.RED);
        var spec = new ImageTransformationSpec(
                new LimitResolution(20, LimitResolution.Mode.KEEP_ASPECT_RATIO), null, null, JPEG_95.encoding());

        var processed = transform("limit-width", source, spec);

        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(20, 10));
    }

    @Test
    void limitHeightScalesDownKeepingTheAspectRatio() throws IOException {
        var source = solidJpeg("source", 40, 20, Color.RED);
        var spec = new ImageTransformationSpec(
                null, new LimitResolution(10, LimitResolution.Mode.KEEP_ASPECT_RATIO), null, JPEG_95.encoding());

        var processed = transform("limit-height", source, spec);

        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(20, 10));
    }

    @Test
    void theResolutionLimitNeverUpscales() throws IOException {
        var source = solidJpeg("source", 40, 20, Color.RED);
        var spec = new ImageTransformationSpec(
                new LimitResolution(100, LimitResolution.Mode.KEEP_ASPECT_RATIO),
                new LimitResolution(100, LimitResolution.Mode.KEEP_ASPECT_RATIO),
                null,
                JPEG_95.encoding());

        var processed = transform("limit-no-upscale", source, spec);

        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(40, 20));
    }

    /** The aspect ratio is applied before the resolution limit: 40x20 pads to 40x40, then scales to 10x10. */
    @Test
    void theAspectRatioIsAppliedBeforeTheResolutionLimit() throws IOException {
        var source = solidJpeg("source", 40, 20, Color.RED);
        var spec = new ImageTransformationSpec(
                new LimitResolution(10, LimitResolution.Mode.KEEP_ASPECT_RATIO),
                null,
                new AspectRatio(1, 1, AspectRatio.Mode.CONTAIN),
                JPEG_95.encoding());

        var processed = transform("ratio-then-limit", source, spec);

        assertThat(processed.metadata()).isEqualTo(new ImageMetadata(10, 10));
    }

    /** The quality is applied: the same noisy image encodes smaller at low quality. */
    @Test
    void jpegQualityChangesTheFileSize() throws IOException {
        var source = noiseJpeg("source", 64, 64);
        var low = transform("quality-low", source,
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Jpeg(10)));
        var high = transform("quality-high", source,
                new ImageTransformationSpec(null, null, null, new ImageEncoding.Jpeg(95)));

        assertThat(Files.size(low.entryPoint())).isLessThan(Files.size(high.entryPoint()));
    }

    // ---- fixture and assertion helpers ----

    private ImageProcessing.ProcessedFile transform(String reportName, Path source, ImageTransformationSpec spec)
            throws IOException {
        var outputDir = Files.createTempDirectory(tempDir, "out-");
        var processed = processor.process(source, outputDir, spec);
        saveReport(reportName, processed.entryPoint());
        return processed;
    }

    /** Keeps the outputs for visual inspection: the automated replacement of the removed docker test. */
    private void saveReport(String reportName, Path entryPoint) {
        try {
            var target = reportDir.resolve(reportName);
            Files.createDirectories(target);
            // The report directory survives between runs, so a repeated run replaces its files.
            Files.copy(
                    entryPoint,
                    target.resolve(entryPoint.getFileName().toString()),
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("could not save the transformation report", e);
        }
    }

    /** Generates a source in the requested format through libvips, not a platform ImageIO codec. */
    private Path sourceInFormat(String extension) throws IOException {
        var jpeg = solidJpeg("fixture-" + extension, 40, 20, Color.RED);
        var source = tempDir.resolve("source-" + extension + "." + extension);
        Vips.run(arena -> {
            var image = VImage.newFromFile(arena, jpeg.toAbsolutePath().toString());
            image.writeToFile(source.toAbsolutePath().toString());
        });
        return source;
    }

    private Path solidJpeg(String name, int width, int height, Color color) throws IOException {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(color);
            graphics.fillRect(0, 0, width, height);
        } finally {
            graphics.dispose();
        }
        return writeJpeg(name, image);
    }

    /** Copies a checked-in fixture into the temp directory so the processor owns a normal file. */
    private Path classpathImage(String name) throws IOException {
        var file = tempDir.resolve(name);
        try (var input = new ClassPathResource(name).getInputStream()) {
            Files.copy(input, file, StandardCopyOption.REPLACE_EXISTING);
        }
        return file;
    }

    /** The left half is one color, the right half the other; the crop assertions sample both. */
    private Path splitJpeg(String name, int width, int height, Color left, Color right) throws IOException {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(left);
            graphics.fillRect(0, 0, width / 2, height);
            graphics.setColor(right);
            graphics.fillRect(width / 2, 0, width - width / 2, height);
        } finally {
            graphics.dispose();
        }
        return writeJpeg(name, image);
    }

    /** Fixed-seed noise: the JPEG quality must visibly change the file size of this one. */
    private Path noiseJpeg(String name, int width, int height) throws IOException {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var random = new Random(42);
        for (var y = 0; y < height; y++)
            for (var x = 0; x < width; x++)
                image.setRGB(x, y, random.nextInt(0xFFFFFF));
        return writeJpeg(name, image);
    }

    private Path writeJpeg(String name, BufferedImage image) throws IOException {
        var file = tempDir.resolve(name + ".jpg");
        assertThat(ImageIO.write(image, "jpg", file.toFile())).isTrue();
        return file;
    }

    /**
     * Asserts one sampled pixel of a lossy round-trip; the codec shifts colors slightly, so each
     * channel only needs to stay close to the fixture color.
     */
    private static void assertPixel(int rgb, Color expected) {
        assertThat((rgb >> 16) & 0xFF).isCloseTo(expected.getRed(), within(60));
        assertThat((rgb >> 8) & 0xFF).isCloseTo(expected.getGreen(), within(60));
        assertThat(rgb & 0xFF).isCloseTo(expected.getBlue(), within(60));
    }

    /**
     * Proves the output really is a JPEG by decoding it with the documented format-specific vips
     * loader. A file with the right magic bytes but a broken body fails here; the old
     * {@code FF D8} prefix check could not catch that.
     */
    private static void assertDecodesAsJpeg(Path file, ImageMetadata expected) {
        Vips.run(arena -> {
            var image = VImage.jpegload(arena, file.toAbsolutePath().toString());
            assertThat(new ImageMetadata(image.getWidth(), image.getHeight())).isEqualTo(expected);
        });
    }

    /**
     * Proves the output really is a WebP by decoding it with the documented format-specific vips
     * loader, replacing the hand-rolled {@code RIFF....WEBP} prefix check.
     */
    private static void assertDecodesAsWebp(Path file, ImageMetadata expected) {
        Vips.run(arena -> {
            var image = VImage.webpload(arena, file.toAbsolutePath().toString());
            assertThat(new ImageMetadata(image.getWidth(), image.getHeight())).isEqualTo(expected);
        });
    }
}
