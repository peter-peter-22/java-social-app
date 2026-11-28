package com.example.media.contract.worker;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.transformation.TransformationSpec;
import org.jspecify.annotations.Nullable;

/**
 * One planned result of a transform, independent of the media kind.
 *
 * <p>The command does not carry a result asset id. The worker allocates a fresh
 * {@link com.example.media.contract.asset.AssetId} for this output on every execution, under the
 * given placement, and reports it in the result. A retry therefore writes to new object keys and
 * cannot collide with the objects of a previous, partially completed execution. The API registers
 * the reported assets only for the execution it accepts.</p>
 */
public interface PlannedOutput<S extends TransformationSpec> {

    /** The named transformation, or null for the incoming result that replaces the original. */
    @Nullable String transformationName();

    /** Where the result's objects live. */
    AssetPlacement placement();

    /** The resolved operations of this output. */
    S spec();

    /** Whether this is the incoming result that replaces the uploaded original as the main asset. */
    default boolean isIncoming() {
        return transformationName() == null;
    }
}
