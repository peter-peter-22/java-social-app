package com.example.media.api.web;

import com.example.media.api.upload.CompleteMediaUpload;
import com.example.media.api.upload.UploadOutcomeWebhookException;
import com.example.media.contract.asset.AssetStatusConflictException;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.VideoTransformResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The endpoint a worker calls back with an async result, one path per media kind. It only maps
 * HTTP: the result becomes the finalize use case's input, so a duplicate delivery finalizes
 * idempotently on the job context.
 *
 * <p>The answers stop the worker's retries: success (including a duplicate delivery) is 204, a
 * result the upload job can never accept (its asset was already cleaned up or finalized
 * inconsistently) is a 4xx, and an unexpected failure is 500.</p>
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "completion", description = "Worker async completion callbacks; internal, never given to browsers.")
public class WorkerCompletionController {
    private final CompleteMediaUpload completeMediaUpload;

    @Operation(
            summary = "Complete an image transform",
            description = "Idempotent on the job context; a duplicate delivery finalizes the same way. "
                    + "The answers stop the worker's retries: success is 204, a result the upload job "
                    + "can never accept is a 4xx (stop retries), an unexpected failure is 500 (retry).",
            responses = {@ApiResponse(responseCode = "204", description = "Finalized (or duplicate); stop retries.")})
    @PostMapping(path = "/completion/image", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> completeImage(@RequestBody ImageTransformResult result) {
        completeMediaUpload.complete(result.job(), result);
        return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "Complete a video transform",
            description = "Same idempotency and retry-stop contract as the image completion.",
            responses = {@ApiResponse(responseCode = "204", description = "Finalized (or duplicate); stop retries.")})
    @PostMapping(path = "/completion/video", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> completeVideo(@RequestBody VideoTransformResult result) {
        completeMediaUpload.complete(result.job(), result);
        return ResponseEntity.noContent().build();
    }

    /**
     * A result the upload job can never accept: stop the worker's retries. The cleanup already deleted
     * the asset ({@link AssetStatusConflictException}), so no finalize can succeed anymore. A foreign
     * key failure ({@link DataIntegrityViolationException}) is the same case: the completion ran
     * against an asset the cleanup already removed (for example, attaching source metadata after
     * the original was deleted), so retrying cannot succeed either.
     */
    @ExceptionHandler({IllegalStateException.class, AssetStatusConflictException.class, DataIntegrityViolationException.class, UploadOutcomeWebhookException.class})
    ResponseEntity<Void> cannotComplete(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }
}
