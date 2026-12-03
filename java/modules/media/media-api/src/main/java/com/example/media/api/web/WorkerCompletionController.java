package com.example.media.api.web;

import com.example.media.api.upload.CompleteMediaUpload;
import com.example.media.contract.asset.AssetStatusConflictException;
import com.example.media.contract.worker.ImageTransformResult;
import com.example.media.contract.worker.VideoTransformResult;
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
 * idempotently on the attempt id.
 *
 * <p>The answers stop the worker's retries: success (including a duplicate delivery) is 204, a
 * result the attempt can never accept (already failed, or a different attempt) is a 4xx, and an
 * unexpected failure is 500.</p>
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@NullMarked
public class WorkerCompletionController {
    private final CompleteMediaUpload completeMediaUpload;

    @PostMapping(path = "/completion/image", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> completeImage(@RequestBody ImageTransformResult result) {
        completeMediaUpload.complete(result.attemptId(), result);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/completion/video", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> completeVideo(@RequestBody VideoTransformResult result) {
        completeMediaUpload.complete(result.attemptId(), result);
        return ResponseEntity.noContent().build();
    }

    /**
     * A result the attempt can never accept: stop the worker's retries. The cleanup already deleted
     * the asset ({@link AssetStatusConflictException}), so no finalize can succeed anymore. A foreign
     * key failure ({@link DataIntegrityViolationException}) is the same case: the completion ran
     * against an asset the cleanup already removed (for example, attaching source metadata after
     * the original was deleted), so retrying cannot succeed either.
     */
    @ExceptionHandler({IllegalStateException.class, AssetStatusConflictException.class, DataIntegrityViolationException.class})
    ResponseEntity<Void> cannotComplete(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }
}
