package com.example.media.imageworker.web;

import com.example.media.contract.worker.ImageTransformCommand;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.imageworker.transform.TransformImage;
import com.example.media.worker.spring.TransformController;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The image worker's transform endpoint. The mapping is the only image-specific part: the shared
 * {@link TransformController} turns the command into the use case's input and the result into the
 * response body, both in the JSON shape the contract defines. This is the endpoint the media API's
 * blocking {@code ImageTransformer} call posts to.
 */
@RestController
@RequestMapping("/api")
@NullMarked
public class ImageTransformController extends TransformController<ImageTransformCommand, ImageTransformResult> {

    public ImageTransformController(TransformImage transformImage) {
        super(transformImage::transform);
    }

    @PostMapping(
            path = "/transform/image",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @Override
    public ImageTransformResult transform(@RequestBody ImageTransformCommand command) {
        return super.transform(command);
    }
}
