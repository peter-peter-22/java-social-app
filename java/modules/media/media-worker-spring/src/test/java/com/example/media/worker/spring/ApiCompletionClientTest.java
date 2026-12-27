package com.example.media.worker.spring;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import com.example.media.contract.worker.FailureClassifier;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.RecoverableException;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.contract.worker.WorkerMedia;
import com.example.media.json.MediaJson;
import org.junit.jupiter.api.Test;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

/**
 * The completion call back to the API travels over HTTP in the contract's JSON shape, to the path
 * of the worker's media kind. The retry policy is the shared one: the adapter marks transport
 * failures and server errors as {@link RecoverableException} and retries them, a 4xx answer is not
 * marked and is not.
 */
class ApiCompletionClientTest {

    private final RestClient.Builder restClientBuilder = RestClient.builder()
            .baseUrl("http://api.test")
            // The result travels in the shared media JSON shape, like the production adapter.
            .configureMessageConverters(converters ->
                    converters.withJsonConverter(new JacksonJsonHttpMessageConverter(MediaJson.create())));
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
    private final RetryTemplate retryTemplate = new RetryTemplate(RetryPolicy.builder()
            .predicate(FailureClassifier::isRecoverable)
            .maxRetries(2)
            .delay(Duration.ZERO)
            .build());

    private final ApiCompletionClient<ImageTransformResult> imageClient = new ApiCompletionClient<>(
            restClientBuilder.build(), retryTemplate, WorkerMedia.IMAGE.completionPath(), "test-admin-key");
    private final ApiCompletionClient<VideoTransformResult> videoClient = new ApiCompletionClient<>(
            restClientBuilder.build(), retryTemplate, WorkerMedia.VIDEO.completionPath(), "test-admin-key");

    private static final UploadJobContext JOB = new UploadJobContext(UploadId.generate(), AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.IMAGE, "image/jpeg", "jpg", "original.jpg", 42),
            List.of(), null, UploadVisibility.PUBLIC, false);
    private static final ImageTransformResult IMAGE_RESULT =
            new ImageTransformResult(JOB, List.of(), null);
    private static final VideoTransformResult VIDEO_RESULT =
            new VideoTransformResult(JOB, List.of(), null);

    @Test
    void reportsTheImageResult() {
        server.expect(requestTo("http://api.test/api/completion/image"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withNoContent());

        assertThatCode(() -> imageClient.complete(IMAGE_RESULT)).doesNotThrowAnyException();
        server.verify();
    }

    @Test
    void reportsTheVideoResult() {
        server.expect(requestTo("http://api.test/api/completion/video"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withNoContent());

        assertThatCode(() -> videoClient.complete(VIDEO_RESULT)).doesNotThrowAnyException();
        server.verify();
    }

    @Test
    void retriesServerErrors() {
        server.expect(requestTo("http://api.test/api/completion/image"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withServerError());
        server.expect(requestTo("http://api.test/api/completion/image"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withServerError());
        server.expect(requestTo("http://api.test/api/completion/image"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withNoContent());

        imageClient.complete(IMAGE_RESULT);
        server.verify();
    }

    @Test
    void retriesTransportFailures() {
        server.expect(requestTo("http://api.test/api/completion/image"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withException(new IOException("connection reset")));
        server.expect(requestTo("http://api.test/api/completion/image"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withNoContent());

        imageClient.complete(IMAGE_RESULT);
        server.verify();
    }

    @Test
    void doesNotRetryClientErrors() {
        server.expect(requestTo("http://api.test/api/completion/image"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT));

        assertThatThrownBy(() -> imageClient.complete(IMAGE_RESULT))
                .isInstanceOf(HttpClientErrorException.class);
        server.verify();
    }

    @Test
    void exhaustedServerErrorsPropagateToTheCaller() {
        for (int i = 0; i <= 2; i++) {
            server.expect(requestTo("http://api.test/api/completion/image"))
                    .andExpect(method(HttpMethod.POST))
                    .andRespond(withServerError());
        }

        assertThatThrownBy(() -> imageClient.complete(IMAGE_RESULT))
                .isInstanceOf(RecoverableException.class)
                .hasCauseInstanceOf(HttpServerErrorException.class);
        server.verify();
    }
}
