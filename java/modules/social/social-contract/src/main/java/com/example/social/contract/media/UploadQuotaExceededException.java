package com.example.social.contract.media;

import java.time.Instant;

/**
 * The upload-permission issuance quota is exhausted. The caller may retry after
 * {@link #retryAt()}; the social API maps this to 429 with a Retry-After header.
 */
public class UploadQuotaExceededException extends RuntimeException {
    private final Instant retryAt;

    public UploadQuotaExceededException(Instant retryAt) {
        super("the upload-permission quota is exhausted until " + retryAt);
        this.retryAt = retryAt;
    }

    public Instant retryAt() {
        return retryAt;
    }
}
