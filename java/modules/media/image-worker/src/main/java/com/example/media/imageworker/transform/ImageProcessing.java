package com.example.media.imageworker.transform;

import com.example.media.contract.asset.ImageMetadata;
import com.example.media.contract.transformation.ImageTransformationSpec;
import com.example.media.worker.MediaProcessing;

/**
 * The image processing port of the worker: read the dimensions of a file and apply one resolved
 * transformation to it. The production implementation is the libvips adapter
 * ({@link ImageProcessor}); the use case tests substitute an in-memory fake.
 *
 * <p>The shape is the shared worker port, so the transform algorithm serves every media kind.</p>
 */
public interface ImageProcessing extends MediaProcessing<ImageTransformationSpec, ImageMetadata> {
}
