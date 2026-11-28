package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.object.ObjectPrefix;

import java.util.List;

/**
 * One produced result of a transform, independent of the media kind.
 * The paths are relative to the output prefix, exactly as they must be registered on the asset.
 * The worker allocates the asset id and prefix on every execution; the API validates them and
 * registers the asset only for the execution it accepts.
 */
public interface CompletedOutput<M> {

    /** The freshly allocated identity of the produced asset. */
    AssetId assetId();

    /** The prefix of the produced objects; it is the asset id. */
    ObjectPrefix prefix();

    /** The entry point of the asset, relative to the prefix. */
    String entryPoint();

    /** Every produced object, relative to the prefix. */
    List<String> objects();

    /** The total size of the produced objects. */
    long bytes();

    /** The media type of the entry point. */
    String contentType();

    /** The recorded metadata of the produced media. */
    M metadata();
}
