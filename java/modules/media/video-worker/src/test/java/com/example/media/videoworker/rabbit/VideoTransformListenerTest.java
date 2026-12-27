package com.example.media.videoworker.rabbit;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.videoworker.transform.TransformVideo;
import com.example.media.worker.spring.ApiCompletionClient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The listener runs the same transform use case as the blocking endpoint and reports the result to
 * the API. A failure on either step throws, so the container retries or dead-letters the message.
 */
class VideoTransformListenerTest {

    private final TransformVideo transformVideo = mock();
    private final ApiCompletionClient<VideoTransformResult> completionClient = mock();
    private final VideoTransformListener listener = new VideoTransformListener(transformVideo, completionClient);

    private static final UploadJobContext JOB = new UploadJobContext(UploadId.generate(), AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.VIDEO, "image/jpeg", "jpg", "original.jpg", 42),
            List.of(), null, UploadVisibility.PUBLIC, false);
    private static final VideoTransformCommand COMMAND = new VideoTransformCommand(
            JOB,
            new ObjectRef("eu-west", "uploads", "3f2b/original_mp4"),
            List.of(new PlannedVideoOutput(
                    null,
                    new AssetPlacement("eu-west", "uploads"),
                    new VideoTransformationSpec(VideoEncoding.Mp4.builder()
                            .video(VideoEncoding.VideoSettings.h264())
                            .audio(VideoEncoding.AudioSettings.aac())
                            .build()))));

    @Test
    void transformsAndCompletes() {
        var result = new VideoTransformResult(JOB, List.of(), null);
        when(transformVideo.transform(COMMAND)).thenReturn(result);

        listener.onCommand(COMMAND);

        verify(transformVideo).transform(COMMAND);
        verify(completionClient).complete(result);
    }

    @Test
    void aTransformFailurePropagates() {
        when(transformVideo.transform(COMMAND)).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> listener.onCommand(COMMAND)).isInstanceOf(IllegalStateException.class);

        verify(completionClient, never()).complete(any());
    }

    @Test
    void aCompletionFailurePropagates() {
        var result = new VideoTransformResult(JOB, List.of(), null);
        when(transformVideo.transform(COMMAND)).thenReturn(result);
        doThrow(new IllegalStateException("api down")).when(completionClient).complete(any());

        assertThatThrownBy(() -> listener.onCommand(COMMAND)).isInstanceOf(IllegalStateException.class);
    }
}
