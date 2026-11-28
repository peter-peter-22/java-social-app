package com.example.media.contract.worker;

/**
 * The RabbitMQ topology names of the media service. The API and the workers share this one
 * definition, so the topology cannot drift between them. Each deployable declares the topology
 * entities it uses from these names.
 *
 * <p>The names are wire vocabulary: an existing value is never renamed, a new media kind adds new
 * names. {@link WorkerMedia} groups the names of one media kind.</p>
 */
public final class MediaQueue {

    /** The exchange the commands are published to. */
    public static final String EXCHANGE = "media.worker.exchange";

    /** The image commands from the API to the image worker. */
    public static final String IMAGE_TRANSFORM = "media.worker.image-transform";
    public static final String IMAGE_COMMAND_ROUTING_KEY = "image.transform";

    /** The video commands from the API to the video worker. */
    public static final String VIDEO_TRANSFORM = "media.worker.video-transform";
    public static final String VIDEO_COMMAND_ROUTING_KEY = "video.transform";

    /** The attempts a worker gave up on, dead-lettered for the API to mark failed. */
    public static final String DEAD_LETTER_EXCHANGE = "media.worker.dead-letter.exchange";
    public static final String IMAGE_FAILED = "media.worker.image-transform.failed";
    public static final String IMAGE_FAILED_ROUTING_KEY = "image-transform.failed";
    public static final String VIDEO_FAILED = "media.worker.video-transform.failed";
    public static final String VIDEO_FAILED_ROUTING_KEY = "video-transform.failed";

    private MediaQueue() {
    }
}

