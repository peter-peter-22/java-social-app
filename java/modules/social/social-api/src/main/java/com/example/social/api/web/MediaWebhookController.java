package com.example.social.api.web;

import com.example.social.api.media.MediaOutcomeWebhookService;
import com.example.social.api.media.MediaWebhookVerifier;
import com.example.media.json.MediaJson;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Receives signed terminal upload outcome webhooks from the media service. */
@RestController
@RequestMapping("/api/internal/media-webhooks")
@RequiredArgsConstructor
@NullMarked
public class MediaWebhookController {
    private final MediaWebhookVerifier verifier;
    private final MediaOutcomeWebhookService outcomes;
    private final tools.jackson.databind.json.JsonMapper jsonMapper = MediaJson.create();

    @PostMapping(path = "/upload-outcome", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> uploadOutcome(
            HttpServletRequest request,
            @RequestHeader(name = "X-Media-Key-Id", required = false) String keyId,
            @RequestHeader(name = "X-Media-Timestamp", required = false) String timestamp,
            @RequestHeader(name = "X-Media-Signature", required = false) String signature,
            @RequestBody byte[] body
    ) {
        verifier.verify(request.getRemoteAddr(), keyId, timestamp, signature, body);
        MediaOutcomeWebhookService.Outcome outcome;
        try {
            outcome = jsonMapper.readValue(body, MediaOutcomeWebhookService.Outcome.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("the webhook payload is invalid", e);
        }
        if (outcome.uploadKey() == null || outcome.uploadKey().isBlank()
                || outcome.permissionId() == null || outcome.permissionId().isBlank()
                || outcome.outcome() == null)
            throw new IllegalArgumentException("the webhook payload is incomplete");
        outcomes.apply(outcome);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }
}
