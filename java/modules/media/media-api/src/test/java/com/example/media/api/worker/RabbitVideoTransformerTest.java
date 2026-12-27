package com.example.media.api.worker;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import com.example.media.contract.worker.VideoTransformCommand;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * The async video adapter publishes the command to the video queue and returns immediately.
 */
class RabbitVideoTransformerTest {

    private final RabbitTemplate rabbitTemplate = mock();
    private final RabbitVideoTransformer adapter =
            new RabbitVideoTransformer(rabbitTemplate, "media.worker.exchange", "video.transform");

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
    void publishesTheCommandToTheVideoQueue() {
        adapter.transformAsync(COMMAND);

        verify(rabbitTemplate).convertAndSend("media.worker.exchange", "video.transform", COMMAND);
    }
}
