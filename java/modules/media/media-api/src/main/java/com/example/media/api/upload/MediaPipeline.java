package com.example.media.api.upload;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.transformation.NamedTransformation;
import com.example.media.contract.transformation.TransformationSpec;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.worker.PlannedOutput;
import com.example.media.contract.worker.TransformCommand;
import com.example.media.contract.worker.TransformResult;
import com.example.media.contract.worker.UploadJobContext;
import com.example.media.contract.worker.WorkerMedia;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** The per-media-kind part of the start-upload use case. */
interface MediaPipeline<
        S extends TransformationSpec,
        O extends PlannedOutput<S>,
        C extends TransformCommand<O>,
        R extends TransformResult<?>> {

    WorkerMedia media();

    default void validateFile(UploadPreparation.ValidatedFile file) {
    }

    S requireSpec(NamedTransformation transformation);

    O plannedOutput(@Nullable String transformationName, AssetPlacement placement, S spec);

    C command(UploadJobContext job, ObjectRef source, List<O> outputs);

    R transform(C command);

    void transformAsync(C command);

    Upload complete(UploadJobContext job, R result);
}
