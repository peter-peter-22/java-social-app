package com.example.media.videoworker.web;

import com.example.media.contract.worker.VideoTransformCommand;
import com.example.media.contract.worker.VideoTransformResult;
import com.example.media.videoworker.transform.TransformVideo;
import com.example.media.worker.spring.TransformController;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The video worker's transform endpoint. The mapping is the only video-specific part: the shared
 * {@link TransformController} turns the command into the use case's input and the result into the
 * response body, both in the JSON shape the contract defines. This is the endpoint the media API's
 * blocking {@code VideoTransformer} call posts to.
 */
@RestController
@RequestMapping("/api")
@NullMarked
public class VideoTransformController extends TransformController<VideoTransformCommand, VideoTransformResult> {

    public VideoTransformController(TransformVideo transformVideo) {
        super(transformVideo::transform);
    }

    @PostMapping(
            path = "/transform/video",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Override
    public VideoTransformResult transform(@RequestBody VideoTransformCommand command) {
        return super.transform(command);
    }
}
