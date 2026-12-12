package com.example.social.api.media;

import com.example.media.contract.format.VideoInputFormats;
import com.example.social.contract.media.UploadPurpose;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The social video permission catalog uses the same formats as the media upload pipeline. */
class UploadPoliciesTest {

    @Test
    void postVideoUsesTheSharedVideoCatalog() {
        var policy = UploadPolicies.forPurpose(UploadPurpose.POST_VIDEO);

        assertThat(policy.allowedFiles()).isEqualTo(VideoInputFormats.SUPPORTED);
        assertThat(policy.requireFile("mp4", "video/mp4")).isEqualTo(VideoInputFormats.MP4);
        assertThat(policy.requireFile("mov", "video/quicktime")).isEqualTo(VideoInputFormats.MOV);
        assertThat(policy.requireFile("webm", "video/webm")).isEqualTo(VideoInputFormats.WEBM);
        assertThat(policy.requireFile("gif", "image/gif")).isEqualTo(VideoInputFormats.GIF);
    }

    @Test
    void postVideoRejectsUnsupportedAndMismatchedFiles() {
        var policy = UploadPolicies.forPurpose(UploadPurpose.POST_VIDEO);

        assertThatThrownBy(() -> policy.requireFile("avi", "video/x-msvideo"))
                .isInstanceOf(MediaAttachmentRejectedException.class);
        assertThatThrownBy(() -> policy.requireFile("mp4", "video/quicktime"))
                .isInstanceOf(MediaAttachmentRejectedException.class);
    }
}
