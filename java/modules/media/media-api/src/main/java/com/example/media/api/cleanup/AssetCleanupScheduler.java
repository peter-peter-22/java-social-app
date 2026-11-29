package com.example.media.api.cleanup;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * The trigger of the periodic asset cleanup, and the only place that knows it runs on a schedule.
 *
 * <p>{@link #cleanup()} reads the same {@code media.cleanup} block as
 * {@link AssetCleanupProperties}: {@code interval} is the delay between the end of one cycle and the
 * start of the next (never a fixed rate, so a slow cycle cannot overlap itself), and
 * {@code initial-delay} keeps startup and short-lived processes quiet. The bean exists only while
 * {@link MediaCleanupConfiguration} is enabled, so a deployment that runs the cleanup somewhere else
 * switches it off here.</p>
 *
 * <p>A failed cycle is logged and swallowed: the schedule must survive it, and whatever the cycle did
 * not finish is retried by the next one.</p>
 */
@Slf4j
@RequiredArgsConstructor
@NullMarked
public class AssetCleanupScheduler {
    private final AssetCleanup assetCleanup;

    @Scheduled(
            fixedDelayString = "${media.cleanup.interval:5m}",
            initialDelayString = "${media.cleanup.initial-delay:1m}")
    void cleanup() {
        try {
            assetCleanup.cleanup();
        } catch (RuntimeException e) {
            log.error("The periodic asset cleanup cycle failed; the next cycle retries.", e);
        }
    }
}
