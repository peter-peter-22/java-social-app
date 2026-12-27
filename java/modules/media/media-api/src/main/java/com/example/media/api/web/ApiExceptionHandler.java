package com.example.media.api.web;

import com.example.media.api.read.VariantNotFoundException;
import com.example.media.api.security.DownloadDeniedException;
import com.example.media.api.upload.UploadNotFoundException;
import com.example.media.api.upload.UploadOutcomeWebhookException;
import com.example.media.api.upload.UploadTooLargeException;
import com.example.media.contract.transformation.TransformationNotFoundException;
import com.example.media.contract.upload.UploadIdTakenException;
import com.example.media.contract.upload.UploadPermissionDeniedException;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Delivers the use case outcomes as HTTP: a missing upload or variant is 404, a request that can
 * never succeed as sent is 400, a denied upload permission is 403, an upload above the intake limit
 * is 413, and an unexpected failure is 500. No catch-all turns a server error into a 404. The advice
 * covers only this application's controllers, so the framework's own answers for unmatched paths
 * and methods keep working.
 */
@Slf4j
@NullMarked
@RestControllerAdvice(basePackages = "com.example.media.api")
public class ApiExceptionHandler {

    @ExceptionHandler({UploadNotFoundException.class, VariantNotFoundException.class})
    ResponseEntity<Void> notFound(RuntimeException exception) {
        return ResponseEntity.notFound().build();
    }

    /**
     * An upload above the intake limit is a complete request that cannot be stored, not bad input
     * syntax. The multipart parser throws the framework exception while it streams the request; the
     * use case throws {@link UploadTooLargeException} if the parsed size still exceeds the limit.
     */
    @ExceptionHandler({MaxUploadSizeExceededException.class, UploadTooLargeException.class})
    ResponseEntity<Void> payloadTooLarge(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
    }

    /**
     * A denied permission is 403: the request is well formed but its credential does not authorize
     * it. Expired and exhausted permissions are subclasses of the denied exception. A denied
     * download credential on a private read is also 403.
     */
    @ExceptionHandler({UploadPermissionDeniedException.class, DownloadDeniedException.class})
    ResponseEntity<Void> forbidden(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }

    @ExceptionHandler({
            IllegalArgumentException.class,
            TransformationNotFoundException.class,
            MissingServletRequestPartException.class,
            HttpMessageConversionException.class,
            MethodArgumentTypeMismatchException.class
    })
    ResponseEntity<Void> badRequest(RuntimeException exception) {
        return ResponseEntity.badRequest().build();
    }

    /**
     * The upload id already has a finalized upload. The finalize itself treats the collision as an
     * idempotent return of the existing upload; a collision that reaches the web layer is a
     * conflict, never a bad request.
     */
    @ExceptionHandler(UploadIdTakenException.class)
    ResponseEntity<Void> uploadIdTaken(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    @ExceptionHandler(UploadOutcomeWebhookException.class)
    ResponseEntity<Void> webhookRejected(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Void> unexpected(Exception exception) {
        log.error("Unexpected failure while serving a media API request", exception);
        return ResponseEntity.internalServerError().build();
    }
}