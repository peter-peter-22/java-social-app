package com.example.social.api.media;

import com.example.media.client.MediaAdminClient;
import com.example.media.contract.transformation.AspectRatio;
import com.example.media.contract.transformation.ImageEncoding;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.contract.transformation.LimitResolution;
import com.example.media.contract.transformation.TransformationSpec;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Provisions the named transformations referenced by {@link UploadPolicies}. Registration is
 * idempotent in the media service: an identical spec reuses its recorded version, so the first
 * social permission request in a process can safely ensure the catalog exists. No transformation
 * logic or media-kind-specific conversion lives here; these are ordinary media specs.
 */
@Component
@RequiredArgsConstructor
@NullMarked
public class MediaTransformationProvisioner {
    private static final LimitResolution.Mode KEEP = LimitResolution.Mode.KEEP_ASPECT_RATIO;

    private final MediaAdminClient media;
    private final Object provisioningLock = new Object();
    private volatile boolean provisioned;

    public void ensureAvailable() {
        if (provisioned) return;
        synchronized (provisioningLock) {
            if (provisioned) return;
            try {
                transformations().forEach(media::registerTransformation);
                provisioned = true;
            } catch (RestClientException e) {
                throw new MediaServiceUnavailableException(
                        "could not provision the social media transformations", e);
            }
        }
    }

    static Map<String, TransformationSpec> transformations() {
        var transformations = new LinkedHashMap<String, TransformationSpec>();
        transformations.put("social-post-image-original", image(null, null, null, 82));
        transformations.put("social-post-image-feed", image(1600, null, null, 80));
        transformations.put("social-post-image-thumb", image(400, null, null, 78));

        transformations.put("social-profile-picture-original", image(null, null, new AspectRatio(1, 1, AspectRatio.Mode.FILL), 86));
        transformations.put("social-profile-picture-large", image(512, null, new AspectRatio(1, 1, AspectRatio.Mode.FILL), 82));
        transformations.put("social-profile-picture-thumb", image(128, null, new AspectRatio(1, 1, AspectRatio.Mode.FILL), 80));

        transformations.put("social-profile-banner-original", image(null, null, null, 86));
        transformations.put("social-profile-banner-wide", image(1500, null, null, 82));
        transformations.put("social-profile-banner-small", image(480, null, null, 80));

        transformations.put("social-post-video-original", mp4(1920));
        transformations.put("social-post-video-mp4", mp4(1280));
        transformations.put("social-post-video-hls", hls());
        return Map.copyOf(transformations);
    }

    private static ImageTransformationSpec image(
            Integer limitWidth, Integer limitHeight, AspectRatio ratio, int quality) {
        return new ImageTransformationSpec(
                limitWidth == null ? null : new LimitResolution(limitWidth, KEEP),
                limitHeight == null ? null : new LimitResolution(limitHeight, KEEP),
                ratio,
                new ImageEncoding.Webp(quality));
    }

    private static VideoTransformationSpec mp4(int widthLimit) {
        var video = VideoEncoding.VideoSettings.builder()
                .codec(VideoEncoding.VideoCodec.H264)
                .limitWidth(new LimitResolution(widthLimit, KEEP))
                .build();
        return new VideoTransformationSpec(new VideoEncoding.Mp4(video, VideoEncoding.AudioSettings.aac(), true));
    }

    private static VideoTransformationSpec hls() {
        var video = VideoEncoding.VideoSettings.builder()
                .codec(VideoEncoding.VideoCodec.H264)
                .limitWidth(new LimitResolution(1280, KEEP))
                .build();
        var tracks = List.of(new VideoEncoding.Hls.HlsTrack(
                "var-720",
                null,
                new LimitResolution(720, KEEP),
                null,
                2_500_000,
                128_000));
        return new VideoTransformationSpec(
                new VideoEncoding.Hls(video, VideoEncoding.AudioSettings.aac(), 6, tracks));
    }
}
