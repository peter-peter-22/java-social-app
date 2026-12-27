package com.example.media.api.worker;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.worker.CompletedVideoOutput;
import com.example.media.contract.worker.FailureClassifier;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.json.MediaJson;
import org.junit.jupiter.api.Test;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * The video's blocking adapter is the shared client with the video path: the command is posted to
 * {@code /api/transform/video} and the result is read from the response. The retry vocabulary is the
 * shared one, already locked by {@code HttpImageTransformerTest}.
 */
class HttpVideoTransformerTest {

    private final RestClient.Builder restClientBuilder = RestClient.builder()
            .baseUrl("http://worker.test")
            .configureMessageConverters(converters ->
                    converters.withJsonConverter(new JacksonJsonHttpMessageConverter(MediaJson.create())));
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
    private final RetryTemplate retryTemplate = new RetryTemplate(RetryPolicy.builder()
            .predicate(FailureClassifier::isRecoverable)
            .maxRetries(2)
            .delay(Duration.ZERO)
            .build());
    private final HttpVideoTransformer adapter =
            new HttpVideoTransformer(restClientBuilder.build(), retryTemplate);

    private static final UploadJobContext JOB = new UploadJobContext(UploadId.generate(), AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.VIDEO, "image/jpeg", "jpg", "original.jpg", 42),
            List.of(), null, UploadVisibility.PUBLIC, false);
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");
    private static final AssetId OUTPUT_ID = AssetId.generate();
    private static final VideoTransformCommand COMMAND = new VideoTransformCommand(
            JOB,
            new ObjectRef("eu-west", "uploads", "3f2b/original_mp4"),
            List.of(new PlannedVideoOutput(
                    null,
                    PLACEMENT,
                    new VideoTransformationSpec(VideoEncoding.Mp4.builder()
                            .video(VideoEncoding.VideoSettings.h264())
                            .audio(VideoEncoding.AudioSettings.aac())
                            .build()))));

    @Test
    void postsTheCommandAndReadsTheResult() {
        var result = new VideoTransformResult(
                JOB,
                List.of(new CompletedVideoOutput(
                        OUTPUT_ID,
                        PLACEMENT.prefixOf(OUTPUT_ID),
                        "result.mp4",
                        List.of("result.mp4"),
                        3,
                        "video/mp4",
                        new VideoMetadata(320, 240, 10_000))),
                new VideoMetadata(320, 240, 10_000));
        server.expect(requestTo("http://worker.test/api/transform/video"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(MediaJson.create().writeValueAsString(result), MediaType.APPLICATION_JSON));

        assertThat(adapter.transform(COMMAND)).isEqualTo(result);
        server.verify();
    }
}
