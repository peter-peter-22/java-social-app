package com.example.media.contract.object;

import java.util.Objects;

/**
 * One object promotion: a server-side copy from a staged object to its permanent media object.
 * The source lives under the staging placement and the destination under the asset's home
 * placement; both use the same asset id prefix and relative object path.
 */
public record ObjectMove(ObjectRef source, ObjectRef destination) {
    public ObjectMove {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
    }
}
