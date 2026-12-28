package com.example.media.api.upload;

import com.example.media.api.security.HmacSupport;
import com.example.media.api.security.SocialWebhookProperties;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.worker.FailureClassifier;
import com.example.media.contract.worker.RecoverableException;
import com.example.media.contract.worker.UploadJobContext;
import com.example.media.json.MediaJson;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

/**
 * Sends terminal upload outcomes to the configured social webhook. The success webhook is a
 * post-commit notification, never a publication gate: its delivery failure is logged by the
 * finalize and leaves the finalized upload published. Failure webhook failures are logged and do
 * not change the already failed outcome.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class SocialOutcomeWebhook {
    private static final String HEADER_KEY_ID = "X-Media-Key-Id";
    private static final String HEADER_TIMESTAMP = "X-Media-Timestamp";
    private static final String HEADER_SIGNATURE = "X-Media-Signature";

    private final SocialWebhookProperties properties;
    private final Clock clock;
    private final ObservationRegistry observationRegistry;

    private final tools.jackson.databind.json.JsonMapper jsonMapper = MediaJson.create();
    private @Nullable RestClient restClient;
    private @Nullable RetryTemplate retryTemplate;

    public record Outcome(UploadId uploadId, String outcome, @Nullable String version, long occurredAt) {
    }

    @PostConstruct
    void initialize() {
        if (!properties.enabled())
            return;
        var httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.connectTimeoutMs()))
                .build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(properties.readTimeoutMs()));
        restClient = RestClient.builder()
                .observationRegistry(observationRegistry)
                .requestFactory(factory)
                // The signed body is sent as raw bytes: the defaults add the byte-array/string
                // converters, and the shared JSON converter keeps the wire shape consistent.
                .configureMessageConverters(converters -> converters
                        .registerDefaults()
                        .withJsonConverter(new JacksonJsonHttpMessageConverter(jsonMapper)))
                .build();
        var policy = RetryPolicy.builder()
                .predicate(FailureClassifier::isRecoverable)
                .maxRetries(properties.maxRetries())
                .delay(Duration.ofMillis(properties.retryDelayMs()))
                .multiplier(2)
                .maxDelay(Duration.ofSeconds(5))
                .build();
        retryTemplate = new RetryTemplate(policy);
    }

    /**
     * Reports a finalized upload after the finalize commit. A rejection or retry exhaustion throws
     * {@link UploadOutcomeWebhookException}; the finalize logs it and leaves the upload published.
     */
    public void success(UploadJobContext context, @Nullable String version) {
        if (!shouldSend(context))
            return;
        try {
            send(context, "SUCCEEDED", version);
        } catch (RuntimeException e) {
            throw new UploadOutcomeWebhookException(
                    "the social success webhook was not accepted for upload " + context.uploadId().value(), e);
        }
    }

    /** Reports a failed upload; delivery failure is logged and leaves the upload failed. */
    public void failure(UploadJobContext context) {
        if (!shouldSend(context))
            return;
        try {
            send(context, "FAILED", null);
        } catch (RuntimeException e) {
            log.warn("Could not deliver the social failure webhook for upload {}", context.uploadId().value(), e);
        }
    }

    private boolean shouldSend(UploadJobContext context) {
        return properties.enabled() && context.hasOutcomeWebhook();
    }

    private void send(UploadJobContext context, String outcome, @Nullable String version) {
        var client = restClient;
        var retry = retryTemplate;
        if (client == null || retry == null)
            return;
        var payload = new Outcome(
                context.uploadId(),
                outcome,
                version,
                clock.instant().getEpochSecond());
        var body = jsonMapper.writeValueAsString(payload);
        retry.invoke(() -> post(client, body));
    }

    private void post(RestClient client, String body) {
        var timestamp = Long.toString(clock.instant().getEpochSecond());
        var signature = HmacSupport.signature(properties.secretFor(properties.keyId()), timestamp + "\n" + body);
        try {
            client.post()
                    .uri(properties.url())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HEADER_KEY_ID, properties.keyId())
                    .header(HEADER_TIMESTAMP, timestamp)
                    .header(HEADER_SIGNATURE, signature)
                    // The body is already serialized JSON and signed as-is: send the exact bytes,
                    // never through the JSON converter (which would re-quote the String).
                    .body(body.getBytes(StandardCharsets.UTF_8))
                    .retrieve()
                    .toBodilessEntity();
        } catch (ResourceAccessException | HttpServerErrorException e) {
            throw new RecoverableException("the social webhook call failed transiently", e);
        }
    }
}
