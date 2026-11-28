package com.example.media.api.worker;

import com.example.media.contract.port.AsyncImageTransformer;
import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.WorkerMedia;
import org.jspecify.annotations.NullMarked;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * The {@link AsyncImageTransformer} port over RabbitMQ: it publishes the command to the image worker
 * queue in the contract's JSON shape and returns immediately, through the shared
 * {@link RabbitTransformPublisher}. The worker runs the same transformation as the blocking call and
 * calls the API completion endpoint with the result.
 */
@NullMarked
public final class RabbitImageTransformer extends RabbitTransformPublisher<ImageTransformCommand>
        implements AsyncImageTransformer {

    public RabbitImageTransformer(RabbitTemplate rabbitTemplate, String exchange, String routingKey) {
        super(rabbitTemplate, exchange, routingKey);
    }

    @Override
    public void transformAsync(ImageTransformCommand command) {
        publish(command);
    }
}

