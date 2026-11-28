package com.example.media.worker.spring;

import com.example.media.contract.worker.FailureClassifier;
import com.example.media.contract.worker.MediaQueue;
import com.example.media.contract.worker.WorkerMedia;
import com.example.media.json.MediaJson;
import org.jspecify.annotations.NullMarked;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.amqp.autoconfigure.RabbitListenerRetrySettingsCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The queue side every worker shares: the command queue of its media kind, the shared JSON message
 * converter, and the retry predicate. The listener retries only the failures the shared
 * {@link FailureClassifier} calls recoverable; an unrecoverable failure cancels the retries and the
 * message is rejected to the dead-letter queue, where the API marks the attempt failed.
 */
@Configuration
@NullMarked
public class WorkerRabbitConfiguration {

    /**
     * The command queue the API also declares; the dead-letter routing key is the failed queue of
     * the same media kind, so a given-up command lands where the API's failed listener consumes it.
     */
    @Bean
    Queue transformQueue(WorkerMedia media) {
        return QueueBuilder.durable(media.commandQueue())
                .withArgument("x-dead-letter-exchange", MediaQueue.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", media.failedRoutingKey())
                .build();
    }

    @Bean
    MessageConverter mediaJsonMessageConverter() {
        // The queue speaks the contract's JSON shape, the same shape the web and the registry use.
        return new JacksonJsonMessageConverter(MediaJson.create(), "com.example.media.contract.*");
    }

    @Bean
    RabbitListenerRetrySettingsCustomizer workerListenerRetry() {
        return settings -> settings.setExceptionPredicate(FailureClassifier::isRecoverable);
    }
}
