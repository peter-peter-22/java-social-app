package com.example.media.api.worker;

import com.example.media.contract.worker.TransformCommand;
import org.jspecify.annotations.NullMarked;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * A media worker's queued call over RabbitMQ: it publishes the command to the worker queue in the
 * contract's JSON shape and returns immediately. The worker runs the same transformation as the
 * blocking call and calls the API completion endpoint with the result.
 *
 * <p>The worker subclass adds only the media kind's exchange and routing key.</p>
 */
@NullMarked
public class RabbitTransformPublisher<C extends TransformCommand<?>> {

    private final RabbitTemplate rabbitTemplate;
    private final String exchange;
    private final String routingKey;

    protected RabbitTransformPublisher(RabbitTemplate rabbitTemplate, String exchange, String routingKey) {
        this.rabbitTemplate = rabbitTemplate;
        this.exchange = exchange;
        this.routingKey = routingKey;
    }

    /** Publishes the command and returns without waiting for the worker. */
    protected void publish(C command) {
        rabbitTemplate.convertAndSend(exchange, routingKey, command);
    }
}
