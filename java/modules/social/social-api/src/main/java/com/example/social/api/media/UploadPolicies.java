package com.example.social.api.media;

import com.example.social.contract.media.DisplayFormat;
import com.example.social.contract.media.UploadPurpose;

import java.util.List;
import java.util.Set;

/** The initial social upload catalog. Transformation names are provisioned in the media service. */
public final class UploadPolicies {
    private static final Set<UploadPolicy.AllowedFile> IMAGE_FILES = Set.of(
            new UploadPolicy.AllowedFile("jpg", "image/jpeg"),
            new UploadPolicy.AllowedFile("jpeg", "image/jpeg"),
            new UploadPolicy.AllowedFile("png", "image/png"),
            new UploadPolicy.AllowedFile("webp", "image/webp"));

    private static final Set<UploadPolicy.AllowedFile> VIDEO_FILES = Set.of(
            new UploadPolicy.AllowedFile("mp4", "video/mp4"),
            new UploadPolicy.AllowedFile("mov", "video/quicktime"),
            new UploadPolicy.AllowedFile("webm", "video/webm"),
            new UploadPolicy.AllowedFile("gif", "image/gif"));

    private static final UploadPolicy POST_IMAGE = new UploadPolicy(
            UploadPurpose.POST_IMAGE,
            UploadPolicy.MediaKind.IMAGE,
            DisplayFormat.IMAGE,
            IMAGE_FILES,
            25_000_000L,
            "social-post-image-original",
            List.of("social-post-image-feed", "social-post-image-thumb"),
            true);

    private static final UploadPolicy POST_VIDEO = new UploadPolicy(
            UploadPurpose.POST_VIDEO,
            UploadPolicy.MediaKind.VIDEO,
            DisplayFormat.VIDEO,
            VIDEO_FILES,
            250_000_000L,
            "social-post-video-original",
            List.of("social-post-video-mp4", "social-post-video-hls"),
            true);

    private static final UploadPolicy PROFILE_PICTURE = new UploadPolicy(
            UploadPurpose.PROFILE_PICTURE,
            UploadPolicy.MediaKind.IMAGE,
            DisplayFormat.IMAGE,
            IMAGE_FILES,
            10_000_000L,
            "social-profile-picture-original",
            List.of("social-profile-picture-large", "social-profile-picture-thumb"),
            true);

    private static final UploadPolicy PROFILE_BANNER = new UploadPolicy(
            UploadPurpose.PROFILE_BANNER,
            UploadPolicy.MediaKind.IMAGE,
            DisplayFormat.IMAGE,
            IMAGE_FILES,
            20_000_000L,
            "social-profile-banner-original",
            List.of("social-profile-banner-wide", "social-profile-banner-small"),
            true);

    private UploadPolicies() {
    }

    public static UploadPolicy forPurpose(UploadPurpose purpose) {
        return switch (purpose) {
            case POST_IMAGE -> POST_IMAGE;
            case POST_VIDEO -> POST_VIDEO;
            case PROFILE_PICTURE -> PROFILE_PICTURE;
            case PROFILE_BANNER -> PROFILE_BANNER;
        };
    }
}
