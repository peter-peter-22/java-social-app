package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.asset.VideoMetadata;
import com.example.media.contract.object.ObjectPrefix;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The produced video output carries the same identity rules as the image one: the prefix is the
 * asset id and every object path stays inside the asset prefix.
 */
class CompletedVideoOutputTest {

    private static final AssetId ID = AssetId.generate();
    private static final VideoMetadata METADATA = new VideoMetadata(320, 240, 10_000);

    @Test
    void acceptsAPrefixThatIsTheAssetId() {
        var output = new CompletedVideoOutput(
                ID,
                new ObjectPrefix("eu-west", "uploads", ID.value().toString()),
                "result.mp4",
                List.of("result.mp4"),
                1,
                "video/mp4",
                METADATA);

        assertThatCode(output::objects).doesNotThrowAnyException();
    }

    @Test
    void acceptsAnHlsPlaylistWithEveryProducedObject() {
        var output = new CompletedVideoOutput(
                ID,
                new ObjectPrefix("eu-west", "uploads", ID.value().toString()),
                "master.m3u8",
                List.of("master.m3u8", "var-0/index.m3u8", "var-0/segment-0.m4s"),
                1,
                "application/vnd.apple.mpegurl",
                METADATA);

        assertThatCode(output::objects).doesNotThrowAnyException();
    }

    @Test
    void rejectsAPrefixOfAnotherAsset() {
        assertThatThrownBy(() -> new CompletedVideoOutput(
                ID,
                new ObjectPrefix("eu-west", "uploads", AssetId.generate().value().toString()),
                "result.mp4",
                List.of("result.mp4"),
                1,
                "video/mp4",
                METADATA))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsObjectPathsThatEscapeTheAssetPrefix() {
        var prefix = new ObjectPrefix("eu-west", "uploads", ID.value().toString());

        assertThatThrownBy(() -> new CompletedVideoOutput(
                ID, prefix, "/absolute.mp4", List.of("/absolute.mp4"), 1, "video/mp4", METADATA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CompletedVideoOutput(
                ID, prefix, "../escape.mp4", List.of("../escape.mp4"), 1, "video/mp4", METADATA))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAListWithoutTheEntryPoint() {
        var prefix = new ObjectPrefix("eu-west", "uploads", ID.value().toString());

        assertThatThrownBy(() -> new CompletedVideoOutput(
                ID, prefix, "master.m3u8", List.of("var-0/index.m3u8"), 1,
                "application/vnd.apple.mpegurl", METADATA))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
