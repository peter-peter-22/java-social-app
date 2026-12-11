package com.example.media.api.upload;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.transformation.NamedTransformation;
import com.example.media.contract.transformation.TransformationSpec;
import com.example.media.contract.upload.AttemptId;
import com.example.media.contract.upload.Upload;
import com.example.media.contract.worker.PlannedOutput;
import com.example.media.contract.worker.TransformCommand;
import com.example.media.contract.worker.TransformResult;
import com.example.media.contract.worker.WorkerMedia;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * The per-media-kind part of the start-upload use case. The upload algorithm — validate the
 * request, reserve the permission, write the original, dispatch to the worker, finalize — is one
 * class; everything that names a media kind is here: the spec check, the planned output, the
 * command, and the two worker calls.
 *
 * @param <S> the transformation spec of the media kind
 * @param <O> the planned output of the media kind
 * @param <C> the worker command of the media kind
 * @param <R> the worker result of the media kind
 */
interface MediaPipeline<
        S extends TransformationSpec,
        O extends PlannedOutput<S>,
        C extends TransformCommand<O>,
        R extends TransformResult<?>> {

    /** The wire vocabulary of the kind, which carries the original's delivery protocol. */
    WorkerMedia media();

    /**
     * Rejects a declared file type this media kind does not accept, before transformations are
     * resolved or anything is reserved. Raw uploads do not use a pipeline and stay unrestricted.
     */
    default void validateFile(UploadPreparation.ValidatedFile file) {
    }

    /** The spec of the named transformation, or a 400 when it belongs to the other media kind. */
    S requireSpec(NamedTransformation transformation);

    O plannedOutput(@Nullable String transformationName, AssetPlacement placement, S spec);

    C command(AttemptId attemptId, ObjectRef source, List<O> outputs);

    R transform(C command);

    void transformAsync(C command);

    Upload complete(AttemptId attemptId, R result);
}
