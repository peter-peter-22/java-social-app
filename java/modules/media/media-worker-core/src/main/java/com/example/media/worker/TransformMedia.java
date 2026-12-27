package com.example.media.worker;

import com.example.media.contract.asset.Asset;
import com.example.media.contract.asset.AssetId;
import com.example.media.contract.object.ObjectAlreadyExistsException;
import com.example.media.contract.object.ObjectPrefix;
import com.example.media.contract.port.ObjectStore;
import com.example.media.contract.transformation.TransformationSpec;
import com.example.media.contract.worker.PlannedOutput;
import com.example.media.contract.worker.TransformCommand;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Objects;

/**
 * The transform algorithm every worker runs, independent of the media kind: download the source,
 * read its metadata, transform it per planned output, upload the results under newly allocated asset
 * prefixes, and report what was produced.
 *
 * <p>The worker owns no lifecycle: every result object is written to the staging placement the
 * planned output names, and the result reports what was produced. The API registers the rows,
 * promotes the kept objects from staging to the media bucket, and finalizes the upload, so a failed
 * run leaves only staging objects that the staging bucket lifecycle expires.</p>
 *
 * <p>Every execution allocates a fresh asset id and prefix for each output. A retried execution
 * therefore never tries to overwrite objects from an earlier, partially completed execution. If
 * the conditional staging write still finds an existing key, a fresh asset id is allocated and
 * the output is retried; the asset id is chosen before any registry row exists. The outputs are
 * reported in the command's order, which is the wire contract with the API.</p>
 */
public final class TransformMedia {
    /** How many fresh asset ids one output tries when the staging key already exists. */
    private static final int MAX_STAGING_COLLISION_ATTEMPTS = 3;

    private final ObjectStore objectStore;
    private final String workDirectoryPrefix;

    /**
     * @param workDirectoryPrefix the temp-directory prefix of this worker, so a stray directory is
     *                            attributable to the deployable that created it
     */
    public TransformMedia(ObjectStore objectStore, String workDirectoryPrefix) {
        this.objectStore = Objects.requireNonNull(objectStore, "objectStore");
        this.workDirectoryPrefix = Objects.requireNonNull(workDirectoryPrefix, "workDirectoryPrefix");
    }

    /**
     * Runs one transform command and reports the produced outputs and the source metadata.
     */
    public <S extends TransformationSpec, M> MediaTransformOutcome<M> transform(
            TransformCommand<? extends PlannedOutput<S>> command,
            MediaProcessing<S, M> processing
    ) {
        var workDir = WorkDirectory.create(workDirectoryPrefix);
        try {
            var source = workDir.resolve("source");
            objectStore.download(command.source(), source);
            var sourceMetadata = processing.readMetadata(source);

            var outputs = new ArrayList<MediaOutput<M>>();
            for (PlannedOutput<S> planned : command.outputs())
                outputs.add(processOutput(workDir, planned, source, processing));
            return new MediaTransformOutcome<>(outputs, sourceMetadata);
        } finally {
            WorkDirectory.delete(workDir);
        }
    }

    /**
     * Transforms the source for one planned output and uploads the produced files under a freshly
     * allocated asset prefix. The fresh identity is what makes retries and staging collisions
     * safe: a colliding staging key makes the upload fail without a replacement, and the output is
     * retried under a new asset id.
     */
    private <S extends TransformationSpec, M> MediaOutput<M> processOutput(
            Path workDir,
            PlannedOutput<S> planned,
            Path source,
            MediaProcessing<S, M> processing
    ) {
        for (int attempt = 1; ; attempt++) {
            var assetId = AssetId.generate();
            var prefix = planned.placement().prefixOf(assetId);
            var outputDir = workDir.resolve(assetId.value().toString());
            WorkDirectory.createDirectory(outputDir);
            try {
                return processUnderPrefix(assetId, prefix, outputDir, planned, source, processing);
            } catch (ObjectAlreadyExistsException collision) {
                WorkDirectory.delete(outputDir);
                if (attempt >= MAX_STAGING_COLLISION_ATTEMPTS)
                    throw collision;
            }
        }
    }

    private <S extends TransformationSpec, M> MediaOutput<M> processUnderPrefix(
            AssetId assetId,
            ObjectPrefix prefix,
            Path outputDir,
            PlannedOutput<S> planned,
            Path source,
            MediaProcessing<S, M> processing
    ) {
        var processed = processing.process(source, outputDir, planned.spec());
        var files = WorkDirectory.files(outputDir);
        var objectPaths = files.stream().map(file -> outputDir.relativize(file).toString()).toList();
        var entryPoint = outputDir.relativize(processed.entryPoint()).toString();
        var entryPointContentType = planned.spec().contentType();
        for (var file : files) {
            var relativePath = outputDir.relativize(file).toString();
            var contentType = Asset.contentTypeForPath(relativePath);
            var isEntryPoint = relativePath.equals(entryPoint);

            if (isEntryPoint && !entryPointContentType.equals(contentType))
                throw new IllegalStateException(
                        "the entry point '%s' with content type '%s' does not match the expected output '%s' of the encoding."
                                .formatted(relativePath, contentType, entryPointContentType));

            // Staging writes are conditional: an existing key fails with ObjectAlreadyExistsException.
            objectStore.put(prefix.resolve(relativePath), file, contentType);
        }

        return new MediaOutput<>(
                assetId,
                prefix,
                entryPoint,
                objectPaths,
                WorkDirectory.totalBytes(files),
                entryPointContentType,
                processed.metadata());
    }
}
