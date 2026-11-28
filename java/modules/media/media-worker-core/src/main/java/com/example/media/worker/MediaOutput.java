package com.example.media.worker;

import com.example.media.contract.asset.AssetId;
import com.example.media.contract.object.ObjectPrefix;

import java.util.List;

/**
 * One result the transform algorithm produced, in the neutral vocabulary of the worker core. The
 * worker maps it to the contract's completed output, which validates it for the wire.
 */
public record MediaOutput<M>(
        AssetId assetId,
        ObjectPrefix prefix,
        String entryPoint,
        List<String> objects,
        long bytes,
        String contentType,
        M metadata
) {
    public MediaOutput {
        objects = List.copyOf(objects);
    }
}
