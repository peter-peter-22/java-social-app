package com.example.media.contract.port;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectMove;
import com.example.media.contract.object.ObjectRef;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;

/**
 * The object store, behind a plain vocabulary.
 * The adapter keeps the vendor types, regions, buckets, and reconciliation; nothing of that leaks
 * into the application services.
 *
 * <p>Objects live in two placements: the regional staging placement holds temporary objects
 * written by uploads and workers; the home placement is the media bucket of the asset's home
 * region and holds the permanent objects of finalized assets. Staging writes never replace an
 * existing object, and promotion copies the kept objects staging to media server-side. Staging
 * objects expire by the staging bucket lifecycle, so a failed upload leaves no lasting objects.</p>
 */
public interface ObjectStore {

    /**
     * The placement values recorded for finalized assets: the home region this store writes from
     * and the media bucket that holds the permanent objects.
     */
    AssetPlacement homePlacement();

    /**
     * The placement of temporary upload and worker objects: the home region and the staging bucket
     * whose lifecycle expires every object.
     */
    AssetPlacement stagingPlacement();

    /**
     * Writes a staging object from a stream. The write is conditional and never replaces an
     * existing object; an existing key fails with
     * {@link com.example.media.contract.object.ObjectAlreadyExistsException}.
     */
    void put(ObjectRef ref, InputStream data, long bytes, String contentType);

    /**
     * Writes a staging object from a file. Chooses the upload strategy inside the adapter; the
     * conditional write never replaces an existing object.
     */
    void put(ObjectRef ref, Path source, String contentType);

    /** Opens an object for reading. */
    InputStream get(ObjectRef ref);

    /** Downloads an object into a local file. Used by workers that transform from disk. */
    void download(ObjectRef ref, Path target);

    /**
     * Promotes the objects with a server-side copy from their staging location to their permanent
     * media location. The copy is the existence check of the finalize: a missing source fails the
     * call, so the finalize does not stat the objects separately. The destination is not guarded
     * against replacement because permanent media keys are fresh asset-id keys and are never
     * reused. The staging object is deleted after each successful copy on a best-effort basis (the
     * staging lifecycle expires it if the delete fails). Objects already copied are not rolled back
     * when a later move fails.
     */
    void promote(List<ObjectMove> moves);

    /** Whether the object exists. */
    boolean exists(ObjectRef ref);

    void delete(ObjectRef ref);
}