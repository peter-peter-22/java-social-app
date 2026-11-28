package com.example.media.contract.worker;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The topology names are wire vocabulary: a live broker keeps the existing queues and routing keys,
 * so these values must not change and the video names are additions.
 */
class MediaQueueTest {

    @Test
    void theImageTopologyNamesAreUnchanged() {
        assertThat(MediaQueue.EXCHANGE).isEqualTo("media.worker.exchange");
        assertThat(MediaQueue.IMAGE_TRANSFORM).isEqualTo("media.worker.image-transform");
        assertThat(MediaQueue.IMAGE_COMMAND_ROUTING_KEY).isEqualTo("image.transform");
        assertThat(MediaQueue.DEAD_LETTER_EXCHANGE).isEqualTo("media.worker.dead-letter.exchange");
        assertThat(MediaQueue.IMAGE_FAILED).isEqualTo("media.worker.image-transform.failed");
        assertThat(MediaQueue.IMAGE_FAILED_ROUTING_KEY).isEqualTo("image-transform.failed");
    }

    @Test
    void theVideoTopologyIsAnAddition() {
        assertThat(MediaQueue.VIDEO_TRANSFORM).isEqualTo("media.worker.video-transform");
        assertThat(MediaQueue.VIDEO_COMMAND_ROUTING_KEY).isEqualTo("video.transform");
        assertThat(MediaQueue.VIDEO_FAILED).isEqualTo("media.worker.video-transform.failed");
        assertThat(MediaQueue.VIDEO_FAILED_ROUTING_KEY).isEqualTo("video-transform.failed");
    }

    @Test
    void workerMediaGroupsTheNamesOfOneKind() {
        assertThat(WorkerMedia.IMAGE.commandQueue()).isEqualTo(MediaQueue.IMAGE_TRANSFORM);
        assertThat(WorkerMedia.IMAGE.failedQueue()).isEqualTo(MediaQueue.IMAGE_FAILED);
        assertThat(WorkerMedia.IMAGE.commandRoutingKey()).isEqualTo(MediaQueue.IMAGE_COMMAND_ROUTING_KEY);
        assertThat(WorkerMedia.IMAGE.failedRoutingKey()).isEqualTo(MediaQueue.IMAGE_FAILED_ROUTING_KEY);
        assertThat(WorkerMedia.IMAGE.transformPath()).isEqualTo("/api/transform/image");
        assertThat(WorkerMedia.IMAGE.completionPath()).isEqualTo("/api/completion/image");

        assertThat(WorkerMedia.VIDEO.commandQueue()).isEqualTo(MediaQueue.VIDEO_TRANSFORM);
        assertThat(WorkerMedia.VIDEO.failedQueue()).isEqualTo(MediaQueue.VIDEO_FAILED);
        assertThat(WorkerMedia.VIDEO.commandRoutingKey()).isEqualTo(MediaQueue.VIDEO_COMMAND_ROUTING_KEY);
        assertThat(WorkerMedia.VIDEO.failedRoutingKey()).isEqualTo(MediaQueue.VIDEO_FAILED_ROUTING_KEY);
        assertThat(WorkerMedia.VIDEO.transformPath()).isEqualTo("/api/transform/video");
        assertThat(WorkerMedia.VIDEO.completionPath()).isEqualTo("/api/completion/video");
    }
}
