package com.example.media.imageworker.rabbit;

import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.MediaQueue;
import com.example.media.imageworker.transform.TransformImage;
import com.example.media.worker.spring.ApiCompletionClient;
import com.example.media.worker.spring.TransformListener;
import org.jspecify.annotations.NullMarked;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * The async entry point of the image worker: the shared {@link TransformListener} runs the same
 * transform use case as the blocking endpoint and then calls the API completion endpoint. The
 * message is acked when the listener returns, so a failure on either step throws and the container
 * retries or dead-letters the message; a redelivery re-runs the transform with fresh result asset
 * ids.
 */
@Component
@NullMarked
public class ImageTransformListener extends TransformListener<ImageTransformCommand, ImageTransformResult> {

    public ImageTransformListener(
            TransformImage transformImage,
            ApiCompletionClient<ImageTransformResult> completionClient
    ) {
        super(transformImage::transform, completionClient);
    }

    @RabbitListener(queues = MediaQueue.IMAGE_TRANSFORM)
    @Override
    public void onCommand(ImageTransformCommand command) {
        super.onCommand(command);
    }
}

