package com.example.media.api.worker;

import com.example.media.contract.port.AsyncVideoTransformer;
import com.example.media.contract.worker.VideoTransformCommand;
import org.jspecify.annotations.NullMarked;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * The {@link AsyncVideoTransformer} port over RabbitMQ: it publishes the command to the video worker
 * queue in the contract's JSON shape and returns immediately, through the shared
 * {@link RabbitTransformPublisher}. The worker runs the same transformation as the blocking call and
 * calls the API completion endpoint with the result.
 */
@NullMarked
public final class RabbitVideoTransformer extends RabbitTransformPublisher<VideoTransformCommand>
        implements AsyncVideoTransformer {

    public RabbitVideoTransformer(RabbitTemplate rabbitTemplate, String exchange, String routingKey) {
        super(rabbitTemplate, exchange, routingKey);
    }

    @Override
    public void transformAsync(VideoTransformCommand command) {
        publish(command);
    }
}
