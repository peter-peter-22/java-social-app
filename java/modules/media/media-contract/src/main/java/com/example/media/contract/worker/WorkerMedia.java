package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetDeliveryProtocol;

/**
 * The media kinds a worker serves, with the wire names of everything that differs between them.
 *
 * <p>A worker deployable and the API both select one constant, so the command queue, the failed
 * queue, the routing keys, and the two HTTP paths of one media kind have a single home. A name here
 * is wire vocabulary: changing a value changes the topology or the HTTP route, so a new value is
 * additive and an existing one is never renamed.</p>
 */
public enum WorkerMedia {

    /** The image worker's blocking and queued transforms. */
    IMAGE(
            MediaQueue.IMAGE_TRANSFORM,
            MediaQueue.IMAGE_FAILED,
            MediaQueue.IMAGE_COMMAND_ROUTING_KEY,
            MediaQueue.IMAGE_FAILED_ROUTING_KEY,
            "/api/transform/image",
            "/api/completion/image",
            AssetDeliveryProtocol.IMAGE),

    /** The video worker's blocking and queued transforms. */
    VIDEO(
            MediaQueue.VIDEO_TRANSFORM,
            MediaQueue.VIDEO_FAILED,
            MediaQueue.VIDEO_COMMAND_ROUTING_KEY,
            MediaQueue.VIDEO_FAILED_ROUTING_KEY,
            "/api/transform/video",
            "/api/completion/video",
            AssetDeliveryProtocol.VIDEO);

    private final String commandQueue;
    private final String failedQueue;
    private final String commandRoutingKey;
    private final String failedRoutingKey;
    private final String transformPath;
    private final String completionPath;
    private final AssetDeliveryProtocol originalDeliveryProtocol;

    WorkerMedia(
            String commandQueue,
            String failedQueue,
            String commandRoutingKey,
            String failedRoutingKey,
            String transformPath,
            String completionPath,
            AssetDeliveryProtocol originalDeliveryProtocol
    ) {
        this.commandQueue = commandQueue;
        this.failedQueue = failedQueue;
        this.commandRoutingKey = commandRoutingKey;
        this.failedRoutingKey = failedRoutingKey;
        this.transformPath = transformPath;
        this.completionPath = completionPath;
        this.originalDeliveryProtocol = originalDeliveryProtocol;
    }

    /** The queue a worker consumes its commands from; the API publishes to it. */
    public String commandQueue() {
        return commandQueue;
    }

    /** The queue a given-up command is dead-lettered to, where the API marks the attempt failed. */
    public String failedQueue() {
        return failedQueue;
    }

    /** The routing key of a command on {@link MediaQueue#EXCHANGE}. */
    public String commandRoutingKey() {
        return commandRoutingKey;
    }

    /** The routing key of a given-up command on {@link MediaQueue#DEAD_LETTER_EXCHANGE}. */
    public String failedRoutingKey() {
        return failedRoutingKey;
    }

    /** The worker's blocking transform endpoint, as the API's HTTP adapter calls it. */
    public String transformPath() {
        return transformPath;
    }

    /** The API's completion endpoint, as the worker's completion adapter calls it. */
    public String completionPath() {
        return completionPath;
    }

    /**
     * The delivery protocol of the uploaded original of this media kind. A transformed result takes
     * its protocol from the encoding instead ({@code AssetDeliveryProtocol.of}).
     */
    public AssetDeliveryProtocol originalDeliveryProtocol() {
        return originalDeliveryProtocol;
    }
}
