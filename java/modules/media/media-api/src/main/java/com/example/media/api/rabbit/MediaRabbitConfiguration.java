package com.example.media.api.rabbit;

import com.example.media.contract.worker.MediaQueue;
import com.example.media.json.MediaJson;
import org.jspecify.annotations.NullMarked;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The queue topology and the message converter of the API. The commands travel in the contract's
 * JSON shape through {@link MediaJson}, the same shape the web and the registry use.
 */
@Configuration
@NullMarked
public class MediaRabbitConfiguration {

    @Bean
    DirectExchange mediaWorkerExchange() {
        return ExchangeBuilder.directExchange(MediaQueue.EXCHANGE).durable(true).build();
    }

    /** The command queue; dead-lettered commands are the attempts the worker gave up on. */
    @Bean
    Queue imageTransformQueue() {
        return transformQueue(MediaQueue.IMAGE_TRANSFORM, MediaQueue.IMAGE_FAILED_ROUTING_KEY);
    }

    @Bean
    Binding imageTransformBinding(Queue imageTransformQueue, DirectExchange mediaWorkerExchange) {
        return BindingBuilder.bind(imageTransformQueue)
                .to(mediaWorkerExchange)
                .with(MediaQueue.IMAGE_COMMAND_ROUTING_KEY);
    }

    /** The video command queue, declared the same way as the image one. */
    @Bean
    Queue videoTransformQueue() {
        return transformQueue(MediaQueue.VIDEO_TRANSFORM, MediaQueue.VIDEO_FAILED_ROUTING_KEY);
    }

    @Bean
    Binding videoTransformBinding(Queue videoTransformQueue, DirectExchange mediaWorkerExchange) {
        return BindingBuilder.bind(videoTransformQueue)
                .to(mediaWorkerExchange)
                .with(MediaQueue.VIDEO_COMMAND_ROUTING_KEY);
    }

    @Bean
    DirectExchange mediaWorkerDeadLetterExchange() {
        return ExchangeBuilder.directExchange(MediaQueue.DEAD_LETTER_EXCHANGE).durable(true).build();
    }

    @Bean
    Queue imageTransformFailedQueue() {
        return QueueBuilder.durable(MediaQueue.IMAGE_FAILED).build();
    }

    @Bean
    Binding imageTransformFailedBinding(
            Queue imageTransformFailedQueue, DirectExchange mediaWorkerDeadLetterExchange) {
        return BindingBuilder.bind(imageTransformFailedQueue)
                .to(mediaWorkerDeadLetterExchange)
                .with(MediaQueue.IMAGE_FAILED_ROUTING_KEY);
    }

    @Bean
    Queue videoTransformFailedQueue() {
        return QueueBuilder.durable(MediaQueue.VIDEO_FAILED).build();
    }

    @Bean
    Binding videoTransformFailedBinding(
            Queue videoTransformFailedQueue, DirectExchange mediaWorkerDeadLetterExchange) {
        return BindingBuilder.bind(videoTransformFailedQueue)
                .to(mediaWorkerDeadLetterExchange)
                .with(MediaQueue.VIDEO_FAILED_ROUTING_KEY);
    }

    /** A durable command queue whose given-up commands reach the failed queue of its media kind. */
    private static Queue transformQueue(String name, String failedRoutingKey) {
        return QueueBuilder.durable(name)
                .withArgument("x-dead-letter-exchange", MediaQueue.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", failedRoutingKey)
                .build();
    }

    @Bean
    MessageConverter mediaJsonMessageConverter() {
        // The trusted package lets the converter deserialize the dead-lettered commands back into
        // the contract types the failed-queue listener takes.
        return new JacksonJsonMessageConverter(MediaJson.create(), "com.example.media.contract.*");
    }
}
