package com.example.media.videoworker.transform;

import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.format.SupportedFileType;
import com.example.media.contract.format.VideoInputFormats;
import com.example.media.contract.transformation.VideoTransformationSpec;
import net.bramp.ffmpeg.FFmpeg;
import net.bramp.ffmpeg.FFmpegExecutor;
import net.bramp.ffmpeg.FFprobe;
import net.bramp.ffmpeg.probe.FFmpegFormat;
import net.bramp.ffmpeg.probe.FFmpegProbeResult;
import net.bramp.ffmpeg.probe.FFmpegStream;
import net.bramp.ffmpeg.shared.CodecType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * The ffmpeg adapter of the video worker. It probes the source, builds the command with
 * {@link FfmpegCommandBuilder}, runs it, and reads the metadata of the result.
 *
 * <p>The ffmpeg and ffprobe binaries are resolved on the first use, not at construction: a host
 * without them must still boot the worker's web and queue side, and the context smoke test runs
 * there. The first transform then fails with the adapter's own message.</p>
 *
 * <p>HLS produces one playlist per variant plus a master playlist. The metadata of an HLS result
 * is the largest variant, because the browser uses it to size the video element; the master playlist
 * probe exposes every variant stream, and {@code readMetadata} selects the largest one.</p>
 */
@Component
public class VideoProcessor implements VideoProcessing {

    private static final int DEFAULT_FRAME_RATE = 30;

    /**
     * The ffprobe demuxers that read the supported contract formats. The demuxer name is the
     * infrastructure's container result; keeping the translation here leaves the contract with
     * only extensions and content types. ffprobe groups MP4 with MOV and WebM with Matroska.
     */
    private static final Map<String, Set<SupportedFileType>> FFPROBE_INPUT_FORMATS = Map.of(
            "mov,mp4,m4a,3gp,3g2,mj2", Set.of(VideoInputFormats.MP4, VideoInputFormats.MOV),
            "matroska,webm", Set.of(VideoInputFormats.WEBM),
            "gif", Set.of(VideoInputFormats.GIF));

    private final AtomicReference<FFmpeg> ffmpeg = new AtomicReference<>();
    private final AtomicReference<FFprobe> ffprobe = new AtomicReference<>();
    private final FfmpegCommandBuilder commands = new FfmpegCommandBuilder();

    public VideoProcessor() {
    }

    VideoProcessor(FFmpeg ffmpeg, FFprobe ffprobe) {
        this.ffmpeg.set(Objects.requireNonNull(ffmpeg, "ffmpeg"));
        this.ffprobe.set(Objects.requireNonNull(ffprobe, "ffprobe"));
    }

    /**
     * Reads the video metadata with ffprobe and selects the largest video stream of an HLS result.
     * The source format is verified against the supported input catalog.
     */
    @Override
    public VideoMetadata readMetadata(Path file) {
        return metadataOf(probeSource(file), file);
    }

    /**
     * Creates the output files of a video transformation and returns the entrypoint and metadata.
     */
    @Override
    public ProcessedFile<VideoMetadata> process(Path source, Path outputDir, VideoTransformationSpec spec) {
        try {
            Files.createDirectories(outputDir);
            var sourceProbe = probeSource(source);
            var sourceVideo = sourceVideo(sourceProbe);
            var hasAudio = sourceProbe.getStreams().stream()
                    .anyMatch(stream -> stream.getCodecType() == CodecType.AUDIO);
            var command = commands.build(
                    source, outputDir, spec, hasAudio,
                    sourceVideo.getWidth(), sourceVideo.getHeight(), frameRate(sourceVideo));
            new FFmpegExecutor(ffmpeg(), ffprobe()).createJob(command.builder()).run();
            return new ProcessedFile<>(command.entryPoint(), readGeneratedMetadata(command.entryPoint()));
        } catch (IOException e) {
            throw new VideoProcessingException("Failed to encode the video: " + source, e);
        } catch (RuntimeException e) {
            if (e instanceof VideoProcessingException || e instanceof InvalidVideoException)
                throw e;
            throw new VideoProcessingException("Failed to encode the video: " + source, e);
        }
    }

    /**
     * Probes the source and verifies the format ffprobe actually selected. The declared upload
     * metadata is checked in the API; this check is the lock on the bytes themselves.
     */
    private FFmpegProbeResult probeSource(Path file) {
        try {
            var probe = ffprobe().probe(file.toAbsolutePath().toString());
            requireSupportedInput(probe, file);
            return probe;
        } catch (IOException e) {
            throw new InvalidVideoException("the video input is unreadable: " + file, e);
        }
    }

    /** Rejects a container family the shared video catalog does not accept. */
    private static void requireSupportedInput(FFmpegProbeResult probe, Path file) {
        var format = probe.getFormat();
        var formatName = format == null ? null : format.getFormatName();
        if (formatName == null || !FFPROBE_INPUT_FORMATS.containsKey(formatName))
            throw new InvalidVideoException(
                    "the video format is not supported: " + formatName + " (" + file + ")");
    }

    /** Reads the metadata of a generated result; output containers are not source inputs. */
    private VideoMetadata readGeneratedMetadata(Path file) {
        try {
            return metadataOf(ffprobe().probe(file.toAbsolutePath().toString()), file);
        } catch (IOException e) {
            throw new VideoProcessingException("Failed to extract video metadata: " + file, e);
        }
    }

    private static VideoMetadata metadataOf(FFmpegProbeResult probe, Path file) {
        var videos = probe.getStreams().stream()
                .filter(stream -> stream.getCodecType() == CodecType.VIDEO)
                .toList();
        if (videos.isEmpty())
            throw new VideoProcessingException("No video stream found in: " + file);

        var largest = videos.stream()
                .max(Comparator.comparingLong(stream -> (long) stream.getWidth() * stream.getHeight()))
                .orElseThrow();
        if (largest.getWidth() <= 0 || largest.getHeight() <= 0)
            throw new VideoProcessingException("The video stream has no dimensions: " + file);

        var durationSeconds = durationSeconds(probe, videos);
        if (durationSeconds <= 0)
            throw new VideoProcessingException("The video duration could not be read: " + file);
        return new VideoMetadata(
                largest.getWidth(),
                largest.getHeight(),
                Math.max(1, Math.round(durationSeconds * 1000)));
    }

    /**
     * The format duration is the reliable one; streams are the fallback for some containers.
     */
    private static double durationSeconds(FFmpegProbeResult probe, List<FFmpegStream> videos) {
        FFmpegFormat format = probe.getFormat();
        if (format != null && format.getDuration() > 0)
            return format.getDuration();
        var videoDuration = videos.stream().mapToDouble(FFmpegStream::getDuration).max().orElse(0);
        if (videoDuration > 0)
            return videoDuration;
        return probe.getStreams().stream().mapToDouble(FFmpegStream::getDuration).max().orElse(0);
    }

    /**
     * The source video stream supplies the dimensions and the GOP frame rate.
     */
    private static FFmpegStream sourceVideo(FFmpegProbeResult probe) {
        var video = probe.getStreams().stream()
                .filter(stream -> stream.getCodecType() == CodecType.VIDEO)
                .findFirst()
                .orElseThrow(() -> new VideoProcessingException("No video stream found in the source"));
        if (video.getWidth() <= 0 || video.getHeight() <= 0)
            throw new VideoProcessingException("The source video stream has no dimensions");
        return video;
    }

    /**
     * The source frame rate feeds the HLS GOP when the transformation does not set one.
     */
    private static int frameRate(FFmpegStream video) {
        var rate = video.getAvgFrameRate();
        if (rate == null || rate.getNumerator() == 0)
            rate = video.getRFrameRate();
        if (rate == null || rate.getNumerator() == 0 || rate.getDenominator() == 0)
            return DEFAULT_FRAME_RATE;
        var value = rate.doubleValue();
        return value > 0 ? Math.max(1, (int) Math.round(value)) : DEFAULT_FRAME_RATE;
    }

    /**
     * The binaries are looked up once, on the first use. The lookup runs the binary, so it is the
     * moment a host without ffmpeg fails the transform.
     */
    private FFmpeg ffmpeg() {
        return resolve(ffmpeg, VideoProcessor::createFfmpeg);
    }

    private FFprobe ffprobe() {
        return resolve(ffprobe, VideoProcessor::createFfprobe);
    }

    private static <T> T resolve(AtomicReference<T> reference, Supplier<T> factory) {
        var value = reference.get();
        if (value == null) {
            value = factory.get();
            if (!reference.compareAndSet(null, value))
                value = reference.get();
        }
        return value;
    }

    private static FFmpeg createFfmpeg() {
        try {
            return new FFmpeg();
        } catch (IOException e) {
            throw new IllegalStateException("ffmpeg is not available", e);
        }
    }

    private static FFprobe createFfprobe() {
        try {
            return new FFprobe();
        } catch (IOException e) {
            throw new IllegalStateException("ffprobe is not available", e);
        }
    }
}
