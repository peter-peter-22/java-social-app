package com.example.social.api.web;

import com.example.social.api.media.MediaAttachmentRejectedException;
import com.example.social.api.media.MediaReceiptNotFoundException;
import com.example.social.api.media.MediaServiceUnavailableException;
import com.example.social.api.media.MediaUploadConflictException;
import com.example.social.api.media.MediaWebhookAuthenticationException;
import com.example.social.api.post.PostNotFoundException;
import com.example.social.api.user.UserNotFoundException;
import com.example.social.contract.media.UploadQuotaExceededException;
import com.example.social.contract.media.UploadReceiptNotUsableException;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Delivers the use case outcomes as HTTP: bad input or a uniqueness violation is 400, bad
 * credentials or a missing or expired credential is 401, forbidden is 403, a missing post or user
 * is 404, and an unexpected failure is 500. The answers carry no body, so only the status carries
 * meaning (a credential must never leak into an error body).
 */
@Slf4j
@NullMarked
@RestControllerAdvice(basePackages = "com.example.social.api")
public class ApiExceptionHandler {

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentNotValidException.class,
            HttpMessageConversionException.class, DataIntegrityViolationException.class,
            MediaAttachmentRejectedException.class})
    ResponseEntity<Void> badRequest(RuntimeException exception) {
        return ResponseEntity.badRequest().build();
    }

    /**
     * A wrong email/password, an unknown/expired/consumed refresh token, or a consumed-chain reuse:
     * the request carries no usable credential. 401, never 403, and never a reason that tells an
     * attacker which half failed.
     */
    @ExceptionHandler({BadCredentialsException.class, AuthenticationException.class})
    ResponseEntity<Void> unauthorized(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    /** A stubbed endpoint (Google OAuth) that is not implemented yet: 501, not 500. */
    @ExceptionHandler(UnsupportedOperationException.class)
    ResponseEntity<Void> notImplemented(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
    }

    /** The upload-permission issuance quota is exhausted: 429 with the wait hint. */
    @ExceptionHandler(UploadQuotaExceededException.class)
    ResponseEntity<Void> uploadQuotaExceeded(UploadQuotaExceededException exception) {
        var waitSeconds = Math.max(1L,
                java.time.Duration.between(java.time.Instant.now(), exception.retryAt()).toSeconds());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(waitSeconds))
                .build();
    }

    /** A post or public user that does not exist: 404. */
    @ExceptionHandler({PostNotFoundException.class, UserNotFoundException.class,
            MediaReceiptNotFoundException.class})
    ResponseEntity<Void> notFound(RuntimeException exception) {
        return ResponseEntity.notFound().build();
    }

    /** A valid upload receipt that was already used or whose media is not finalized and ready: 409. */
    @ExceptionHandler({MediaWebhookAuthenticationException.class})
    ResponseEntity<Void> webhookForbidden(RuntimeException exception) {
        log.warn("Rejected a media outcome webhook: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }

    @ExceptionHandler({MediaUploadConflictException.class, UploadReceiptNotUsableException.class})
    ResponseEntity<Void> conflict(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    /** The media service cannot answer; the caller may retry unchanged: 503. */
    @ExceptionHandler(MediaServiceUnavailableException.class)
    ResponseEntity<Void> mediaUnavailable(RuntimeException exception) {
        log.warn("The media service is unavailable while serving a social request", exception);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Void> unexpected(Exception exception) {
        log.error("Unexpected failure while serving a social API request", exception);
        return ResponseEntity.internalServerError().build();
    }
}

