package com.example.media.videoworker.rabbit;

import com.example.media.contract.worker.MediaQueue;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.videoworker.transform.TransformVideo;
import com.example.media.worker.spring.ApiCompletionClient;
import com.example.media.worker.spring.TransformListener;
import org.jspecify.annotations.NullMarked;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * The async entry point of the video worker: the shared {@link TransformListener} runs the same
 * transform use case as the blocking endpoint and then calls the API completion endpoint. The
 * message is acked when the listener returns, so a failure on either step throws and the container
 * retries or dead-letters the message; a redelivery re-runs the transform with fresh result asset
 * ids.
 */
@Component
@NullMarked
public class VideoTransformListener extends TransformListener<VideoTransformCommand, VideoTransformResult> {

    public VideoTransformListener(
            TransformVideo transformVideo,
            ApiCompletionClient<VideoTransformResult> completionClient
    ) {
        super(transformVideo::transform, completionClient);
    }

    @RabbitListener(queues = MediaQueue.VIDEO_TRANSFORM)
    @Override
    public void onCommand(VideoTransformCommand command) {
        super.onCommand(command);
    }
}
