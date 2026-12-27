package com.example.media.videoworker.web;

import com.example.media.contract.upload.UploadId;
import com.example.media.contract.upload.UploadVisibility;
import com.example.media.contract.worker.OriginalFile;
import com.example.media.contract.worker.UploadJobContext;

import com.example.media.contract.asset.AssetDeliveryProtocol;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.transformation.VideoEncoding;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.contract.worker.CompletedVideoOutput;
import com.example.media.contract.worker.PlannedVideoOutput;
import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.videoworker.transform.TransformVideo;
import com.example.media.worker.spring.MediaJsonConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The transform endpoint only maps HTTP: the command in the contract's JSON shape becomes the use
 * case's input and the result becomes the response body. A command that can never succeed as sent
 * is 400 and an unexpected failure is 500.
 */
@WebMvcTest(VideoTransformController.class)
// The slice does not scan the application's configuration; the JSON customizer must be imported
// so the mapper speaks the shared media shape.
@Import(MediaJsonConfiguration.class)
class VideoTransformControllerTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @MockitoBean
    TransformVideo transformVideo;

    private static final UploadJobContext JOB = new UploadJobContext(UploadId.generate(), AssetId.generate(),
            new OriginalFile(AssetDeliveryProtocol.VIDEO, "image/jpeg", "jpg", "original.jpg", 42),
            List.of(), null, UploadVisibility.PUBLIC, false);
    private static final AssetPlacement PLACEMENT = new AssetPlacement("eu-west", "uploads");

    @Test
    void transformsAVideo() throws Exception {
        var command = new VideoTransformCommand(
                JOB,
                new ObjectRef("eu-west", "uploads", "3f2b/original_mp4"),
                List.of(new PlannedVideoOutput(null, PLACEMENT, mp4())));
        var outputId = AssetId.generate();
        var result = new VideoTransformResult(
                JOB,
                List.of(new CompletedVideoOutput(
                        outputId,
                        PLACEMENT.prefixOf(outputId),
                        "result.mp4",
                        List.of("result.mp4"),
                        3,
                        "video/mp4",
                        new VideoMetadata(320, 240, 10_000))),
                new VideoMetadata(320, 240, 10_000));
        when(transformVideo.transform(any())).thenReturn(result);

        mockMvc.perform(post("/api/transform/video")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(command)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.job.originalAssetId.value").value(JOB.originalAssetId().value().toString()));

        verify(transformVideo).transform(command);
    }

    @Test
    void badInputIsBadRequest() throws Exception {
        // the contract rejects a command without planned outputs
        var body = """
                {"job":null,"source":{"region":"eu-west","bucket":"uploads","key":"3f2b/original_mp4"},"outputs":[]}
                """;

        mockMvc.perform(post("/api/transform/video")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unexpectedFailureIsServerError() throws Exception {
        var command = new VideoTransformCommand(
                JOB,
                new ObjectRef("eu-west", "uploads", "3f2b/original_mp4"),
                List.of(new PlannedVideoOutput(null, PLACEMENT, mp4())));
        when(transformVideo.transform(any())).thenThrow(new RuntimeException("boom"));

        mockMvc.perform(post("/api/transform/video")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(command)))
                .andExpect(status().isInternalServerError());
    }

    private static VideoTransformationSpec mp4() {
        return new VideoTransformationSpec(VideoEncoding.Mp4.builder()
                .video(VideoEncoding.VideoSettings.h264())
                .audio(VideoEncoding.AudioSettings.aac())
                .build());
    }
}
