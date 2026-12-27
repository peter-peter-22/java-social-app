package com.example.media.videoworker.transform;

import com.example.media.contract.transformation.LimitResolution;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import net.bramp.ffmpeg.builder.AbstractFFmpegOutputBuilder;
import net.bramp.ffmpeg.builder.FFmpegBuilder;
import net.bramp.ffmpeg.builder.HlsVariant;
import net.bramp.ffmpeg.builder.Strict;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Maps a resolved video transformation to the ffmpeg command line. The class is deliberately free
 * of process execution so the argument shape can be unit tested without an ffmpeg binary; the
 * process runner is {@link VideoProcessor}.
 *
 * <p>The target dimensions of every output are computed from the probed source dimensions and
 * emitted as a direct output size ({@code -s} for MP4, {@code -s:v:N} for an HLS variant). This
 * keeps the aspect ratio and the even-dimension requirement in one Java calculation instead of a
 * set of ffmpeg filter expressions, and it needs no filter graph at all.</p>
 *
 * <p>Every output disables source metadata ({@code -map_metadata -1}, {@code -map_chapters -1}) so
 * phone/container tags and location metadata are not inherited from the upload.</p>
 *
 * <p>Per-stream settings are not exposed by {@code net.bramp.ffmpeg}'s builder API, so the HLS
 * variants use output-level extra arguments (stream specifiers such as {@code -b:v:0} and
 * {@code -map}). Keeping all of that syntax here is what keeps it out of the domain.</p>
 */
final class FfmpegCommandBuilder {

    static final String MP4_ENTRY_POINT = "result.mp4";
    static final String HLS_MASTER_PLAYLIST = "master.m3u8";
    private static final String HLS_VARIANT_PLAYLIST = "var-%v/index.m3u8";
    private static final String HLS_SEGMENT_FILE = "var-%v/segment-%d.m4s";

    /**
     * The entrypoint of the output and the builder that writes it.
     */
    record BuiltCommand(FFmpegBuilder builder, Path entryPoint) {
    }

    /**
     * The even, aspect-preserving dimensions of one output.
     */
    private record Resolution(int width, int height) {
    }

    BuiltCommand build(
            Path source,
            Path outputDir,
            VideoTransformationSpec spec,
            boolean hasAudio,
            int sourceWidth,
            int sourceHeight,
            int sourceFrameRate
    ) {
        return switch (spec.encoding()) {
            case VideoEncoding.Mp4 mp4 -> mp4(source, outputDir, mp4, hasAudio, sourceWidth, sourceHeight);
            case VideoEncoding.Hls hls -> hls(
                    source, outputDir, hls, hasAudio, sourceWidth, sourceHeight, sourceFrameRate);
        };
    }

    private BuiltCommand mp4(
            Path source,
            Path outputDir,
            VideoEncoding.Mp4 mp4,
            boolean hasAudio,
            int sourceWidth,
            int sourceHeight
    ) {
        var entryPoint = outputDir.resolve(MP4_ENTRY_POINT);
        var output = new FFmpegBuilder()
                .overrideOutputFiles(true)
                .setInput(source)
                .done()
                .addOutput(entryPoint);

        applyCommonVideo(output, mp4.video(), true);
        // The source is re-encoded, but ffmpeg copies container/stream metadata by default. Media
        // objects must not carry source GPS, device, or other private metadata.
        output.addExtraArgs("-map_metadata", "-1", "-map_chapters", "-1");
        var target = targetResolution(
                sourceWidth, sourceHeight, mp4.video().limitWidth(), mp4.video().limitHeight());
        if (needsScale(target, sourceWidth, sourceHeight))
            output.setVideoResolution(target.width(), target.height());

        if (hasAudio && !mp4.audio().disabled())
            applyAudio(output, mp4.audio(), true);
        else
            output.disableAudio();
        output.addExtraArgs("-map", "0:v:0");
        if (hasAudio && !mp4.audio().disabled())
            output.addExtraArgs("-map", "0:a:0?");
        if (!Boolean.FALSE.equals(mp4.fastStart()))
            output.setVideoMovFlags("+faststart");

        return new BuiltCommand(output.done(), entryPoint);
    }

    private BuiltCommand hls(
            Path source,
            Path outputDir,
            VideoEncoding.Hls hls,
            boolean hasAudio,
            int sourceWidth,
            int sourceHeight,
            int sourceFrameRate
    ) {
        var entryPoint = outputDir.resolve(HLS_MASTER_PLAYLIST);
        var output = new FFmpegBuilder()
                .overrideOutputFiles(true)
                .setInput(source)
                .done()
                .addHlsOutput(outputDir.resolve(HLS_VARIANT_PLAYLIST));

        output.setHlsTime(hls.segmentSeconds(), TimeUnit.SECONDS)
                .setHlsSegmentFileName(outputDir.resolve(HLS_SEGMENT_FILE).toString())
                .setHlsPlaylistType("vod")
                .setHlsListSize(0)
                .setMasterPlName(HLS_MASTER_PLAYLIST)
                .addExtraArgs("-hls_segment_type", "fmp4", "-hls_flags", "independent_segments");

        // Do not copy source container metadata into the playlists/segments either.
        output.addExtraArgs("-map_metadata", "-1", "-map_chapters", "-1");

        // The rate control is emitted per variant below so a track can override the defaults
        // without relying on ffmpeg's precedence between -crf and -crf:v:N.
        applyCommonVideo(output, hls.video(), false);

        var frameRate = hls.video().frameRate() != null
                ? hls.video().frameRate()
                : Math.max(1, sourceFrameRate);
        var groupOfFrames = hls.video().groupOfFrames() != null
                ? hls.video().groupOfFrames()
                : Math.max(1, hls.segmentSeconds() * frameRate);
        output.addExtraArgs("-g", Integer.toString(groupOfFrames));
        // Only libx264 reads the scene-change threshold; the other encoders would log it as an
        // unused option. -g fixes the longest keyframe distance for every codec anyway.
        if (hls.video().codec() == VideoEncoding.VideoCodec.H264)
            output.addExtraArgs("-sc_threshold", "0");

        var hasTrackedAudio = hasAudio && !hls.audio().disabled();
        if (hasTrackedAudio)
            applyAudio(output, hls.audio(), false);
        else
            output.disableAudio();

        var targets = hls.tracks().stream()
                .map(track -> targetResolution(
                        sourceWidth, sourceHeight,
                        effectiveLimit(track.limitWidth(), hls.video().limitWidth()),
                        effectiveLimit(track.limitHeight(), hls.video().limitHeight())))
                .toList();

        for (int i = 0; i < hls.tracks().size(); i++) {
            var track = hls.tracks().get(i);
            var variant = new HlsVariant().addVideo(i).setName(track.name());
            if (hasTrackedAudio)
                variant.addAudio(i);
            output.addVariant(variant);

            output.addExtraArgs("-map", "0:v:0");
            if (hasTrackedAudio)
                output.addExtraArgs("-map", "0:a:0");

            var target = targets.get(i);
            if (needsScale(target, sourceWidth, sourceHeight))
                output.addExtraArgs(
                        "-s:v:" + i,
                        target.width() + "x" + target.height());

            var videoBitrate = Objects.requireNonNull(
                    track.videoBitrate() != null ? track.videoBitrate() : hls.video().videoBitrate(),
                    "the domain guarantees a video bitrate for every HLS track");
            output.addExtraArgs("-b:v:" + i, videoBitrate.toString());

            var constantRateFactor = track.constantRateFactor() != null
                    ? track.constantRateFactor()
                    : hls.video().constantRateFactor();
            if (constantRateFactor != null)
                output.addExtraArgs("-crf:v:" + i, constantRateFactor.toString());

            if (hasTrackedAudio) {
                var audioBitrate = track.audioBitrate() != null
                        ? track.audioBitrate()
                        : hls.audio().bitrate();
                if (audioBitrate != null)
                    output.addExtraArgs("-b:a:" + i, audioBitrate.toString());
            }
        }

        return new BuiltCommand(output.done(), entryPoint);
    }

    private static void applyCommonVideo(
            AbstractFFmpegOutputBuilder<?> output,
            VideoEncoding.VideoSettings video,
            boolean rateControl
    ) {
        output.setVideoCodec(encoder(video.codec()));
        output.setVideoPixelFormat("yuv420p");
        // Apple clients only accept HEVC with the hvc1 sample entry; ffmpeg's default for libx265
        // is hev1. The option applies to the MP4 output and to the fMP4 init segment of HLS.
        if (video.codec() == VideoEncoding.VideoCodec.HEVC)
            output.addExtraArgs("-tag:v", "hvc1");
        if (video.preset() != null)
            applyPreset(output, video.codec(), video.preset());
        if (video.frameRate() != null)
            output.setVideoFrameRate(video.frameRate(), 1);
        if (rateControl) {
            if (video.constantRateFactor() != null)
                output.setConstantRateFactor(video.constantRateFactor());
            if (video.videoBitrate() != null)
                output.setVideoBitRate(video.videoBitrate());
            // VP9 applies CRF only in constant-quality mode. Without -b:v 0 ffmpeg keeps a
            // default bitrate target and treats the CRF as a ceiling.
            if (video.codec() == VideoEncoding.VideoCodec.VP9
                    && video.constantRateFactor() != null
                    && video.videoBitrate() == null)
                output.addExtraArgs("-b:v", "0");
        }
        if (Boolean.TRUE.equals(video.allowExperimental()))
            output.setStrict(Strict.EXPERIMENTAL);
    }

    /**
     * Maps the codec-independent preset to the speed option of the encoder. libx264 and libx265
     * take the preset names directly, libvpx-vp9 has a deadline/cpu-used pair, and SVT-AV1 takes
     * a number from 0 (slowest) to 13 (fastest). The mapping is documented with the codecs in
     * {@code video-codecs.md}.
     */
    private static void applyPreset(
            AbstractFFmpegOutputBuilder<?> output,
            VideoEncoding.VideoCodec codec,
            VideoEncoding.VideoEncodingPreset preset
    ) {
        switch (codec) {
            case H264, HEVC -> output.setPreset(preset.name());
            case VP9 -> output.addExtraArgs(
                    "-deadline", vp9Deadline(preset),
                    "-cpu-used", Integer.toString(vp9CpuUsed(preset)),
                    "-row-mt", "1");
            case AV1 -> output.addExtraArgs("-preset", Integer.toString(svtAv1Preset(preset)));
        }
    }

    private static String vp9Deadline(VideoEncoding.VideoEncodingPreset preset) {
        return switch (preset) {
            case ultrafast, superfast, veryfast, faster -> "realtime";
            case fast, medium, slow, slower -> "good";
            case veryslow, placebo -> "best";
        };
    }

    private static int vp9CpuUsed(VideoEncoding.VideoEncodingPreset preset) {
        return switch (preset) {
            case ultrafast -> 8;
            case superfast -> 7;
            case veryfast -> 6;
            case faster, fast -> 5;
            case medium -> 4;
            case slow -> 2;
            case slower -> 1;
            case veryslow, placebo -> 0;
        };
    }

    private static int svtAv1Preset(VideoEncoding.VideoEncodingPreset preset) {
        return switch (preset) {
            case ultrafast -> 13;
            case superfast -> 12;
            case veryfast -> 11;
            case faster -> 10;
            case fast -> 9;
            case medium -> 8;
            case slow -> 6;
            case slower -> 5;
            case veryslow -> 2;
            case placebo -> 0;
        };
    }

    private static void applyAudio(
            AbstractFFmpegOutputBuilder<?> output,
            VideoEncoding.AudioSettings audio,
            boolean rateControl
    ) {
        if (audio.disabled()) {
            output.disableAudio();
            return;
        }
        output.setAudioCodec(encoder(audio.codec()));
        if (rateControl && audio.bitrate() != null)
            output.setAudioBitRate(audio.bitrate());
        if (audio.channels() != null)
            output.setAudioChannels(audio.channels());
        if (audio.sampleRateHz() != null)
            output.setAudioSampleRate(audio.sampleRateHz());
    }

    /**
     * Computes the even, aspect-preserving target inside the configured limits. The scale never
     * exceeds 1, so a limit never upscales. A single-axis limit keeps the other axis proportional.
     */
    private static Resolution targetResolution(
            int sourceWidth,
            int sourceHeight,
            @Nullable LimitResolution limitWidth,
            @Nullable LimitResolution limitHeight
    ) {
        var maxWidth = limitWidth == null ? Integer.MAX_VALUE : even(limitWidth.pixels());
        var maxHeight = limitHeight == null ? Integer.MAX_VALUE : even(limitHeight.pixels());
        var scale = Math.min(1.0, Math.min((double) maxWidth / sourceWidth, (double) maxHeight / sourceHeight));
        return new Resolution(
                roundEven(sourceWidth * scale),
                roundEven(sourceHeight * scale));
    }

    private static boolean needsScale(Resolution resolution, int sourceWidth, int sourceHeight) {
        return resolution.width() != sourceWidth || resolution.height() != sourceHeight;
    }

    private static @Nullable LimitResolution effectiveLimit(
            @Nullable LimitResolution trackLimit,
            @Nullable LimitResolution playlistLimit
    ) {
        return trackLimit != null ? trackLimit : playlistLimit;
    }

    /**
     * Rounds a limit down to an even number so a limit is never exceeded.
     */
    private static int even(int pixels) {
        return Math.max(2, pixels & ~1);
    }

    /**
     * Rounds the computed dimension to the nearest even number, with a floor of 2.
     */
    private static int roundEven(double pixels) {
        return Math.max(2, (int) Math.round(pixels / 2.0) * 2);
    }

    private static String encoder(VideoEncoding.VideoCodec codec) {
        return switch (codec) {
            case H264 -> "libx264";
            case HEVC -> "libx265";
            case VP9 -> "libvpx-vp9";
            case AV1 -> "libsvtav1";
        };
    }

    private static String encoder(VideoEncoding.AudioCodec codec) {
        return switch (codec) {
            case AAC -> "aac";
            case OPUS -> "libopus";
            case MP3 -> "libmp3lame";
            case FLAC -> "flac";
        };
    }
}
