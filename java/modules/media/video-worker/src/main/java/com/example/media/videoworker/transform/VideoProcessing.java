package com.example.media.videoworker.transform;

import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.transformation.VideoTransformationSpec;
import com.example.media.worker.MediaProcessing;

/**
 * The video processing port of the worker: read the dimensions of a file and apply one resolved
 * transformation to it. The production implementation is the ffmpeg adapter ({@link VideoProcessor}).
 *
 * <p>The shape is the shared worker port, so the transform algorithm serves every media kind.</p>
 */
public interface VideoProcessing extends MediaProcessing<VideoTransformationSpec, VideoMetadata> {
}
