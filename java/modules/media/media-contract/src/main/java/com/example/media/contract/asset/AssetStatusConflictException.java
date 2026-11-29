package com.example.media.contract.asset;

/**
 * An asset was not in the status a lifecycle step expected.
 *
 * <p>The guarded status transitions ({@link com.example.media.contract.port.AssetStore#setStatus})
 * report a lost race this way: a concurrent step already moved the asset, or its registration is
 * gone. The transition that raised it wrote nothing, so the caller can either fail its own
 * transaction or skip the asset and let the next cycle see the settled status.</p>
 */
public class AssetStatusConflictException extends RuntimeException {
    public AssetStatusConflictException(String message) {
        super(message);
    }
}
