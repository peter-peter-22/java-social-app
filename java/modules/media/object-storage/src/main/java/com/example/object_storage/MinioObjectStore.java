package com.example.object_storage;

import com.example.media.contract.asset.AssetPlacement;
import com.example.media.contract.object.ObjectAlreadyExistsException;
import com.example.media.contract.object.ObjectMove;
import com.example.media.contract.object.ObjectRef;
import com.example.media.contract.port.ObjectStore;
import com.example.object_storage.regional.MinioConfig;
import com.example.object_storage.regional.MinioProperties;
import io.minio.CopyObjectArgs;
import io.minio.CopySource;
import io.minio.DownloadObjectArgs;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.UploadObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.errors.InsufficientDataException;
import io.minio.errors.InternalException;
import io.minio.errors.InvalidResponseException;
import io.minio.errors.ServerException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * The Minio-backed {@link ObjectStore} of the clean media service.
 * The vendor types, the regions, the buckets, and the reconciliation stay inside this adapter:
 * every method translates the plain contract values to Minio calls against the client of the
 * referenced region. Uploads and workers write conditional staging objects; finalization promotes
 * the kept objects to the versioned media bucket with a server-side copy.
 */
@Repository
@RequiredArgsConstructor
@NullMarked
@Slf4j
public class MinioObjectStore implements ObjectStore {
    private final MinioConfig minioConfig;
    private final MinioProperties minioProperties;

    @Override
    public AssetPlacement homePlacement() {
        return new AssetPlacement(
                minioProperties.homeRegion(),
                minioProperties.media().bucketName());
    }

    @Override
    public AssetPlacement stagingPlacement() {
        return new AssetPlacement(
                minioProperties.homeRegion(),
                minioProperties.staging().bucketName());
    }

    @Override
    public void put(ObjectRef ref, InputStream data, long bytes, String contentType) {
        // The port forbids overwrites: the conditional header makes Minio refuse an existing key.
        try {
            client(ref.region()).putObject(PutObjectArgs.builder()
                    .bucket(ref.bucket())
                    .object(ref.key())
                    .stream(data, bytes, -1)
                    .contentType(contentType)
                    .extraHeaders(Map.of("If-None-Match", "*"))
                    .build());
        } catch (Exception e) {
            throw putFailure("Failed to upload input stream", ref, e);
        }
    }

    @Override
    public void put(ObjectRef ref, Path source, String contentType) {
        try {
            client(ref.region()).uploadObject(UploadObjectArgs.builder()
                    .bucket(ref.bucket())
                    .object(ref.key())
                    .filename(source.toString())
                    .contentType(contentType)
                    .extraHeaders(Map.of("If-None-Match", "*"))
                    .build());
        } catch (Exception e) {
            throw putFailure("Failed to upload file", ref, e);
        }
    }

    @Override
    public InputStream get(ObjectRef ref) {
        try {
            return client(ref.region()).getObject(GetObjectArgs.builder()
                    .bucket(ref.bucket())
                    .object(ref.key())
                    .build());
        } catch (Exception e) {
            throw failure("Failed to read object from MinIO", e);
        }
    }

    @Override
    public void download(ObjectRef ref, Path target) {
        try {
            client(ref.region()).downloadObject(DownloadObjectArgs.builder()
                    .bucket(ref.bucket())
                    .object(ref.key())
                    .filename(target.toString())
                    .build());
        } catch (Exception e) {
            throw failure("Failed to download file", e);
        }
    }

    /**
     * Promotes one object at a time with a server-side copy from the staging bucket to the media
     * bucket. The copy is the existence check: a missing source fails with the Minio
     * {@code NoSuchKey} error. The destination carries no no-replace guard because permanent media
     * keys are fresh asset-id keys and are never reused. The staging object is deleted after a
     * successful copy on a best-effort basis: a failed delete is logged and the staging lifecycle
     * expires the object.
     */
    @Override
    public void promote(List<ObjectMove> moves) {
        for (var move : moves)
            promote(move);
    }

    private void promote(ObjectMove move) {
        var client = client(move.source().region());
        try {
            client.copyObject(CopyObjectArgs.builder()
                    .bucket(move.destination().bucket())
                    .object(move.destination().key())
                    .source(CopySource.builder()
                            .bucket(move.source().bucket())
                            .object(move.source().key())
                            .build())
                    .build());
        } catch (Exception e) {
            throw failure("Failed to promote object", e);
        }
        try {
            client.removeObject(RemoveObjectArgs.builder()
                    .bucket(move.source().bucket())
                    .object(move.source().key())
                    .build());
        } catch (Exception e) {
            log.warn("Could not delete the promoted staging object {}/{}/{}; the staging lifecycle "
                            + "expires it.",
                    move.source().region(), move.source().bucket(), move.source().key(), e);
        }
    }

    @Override
    public boolean exists(ObjectRef ref) {
        try {
            client(ref.region()).statObject(StatObjectArgs.builder()
                    .bucket(ref.bucket())
                    .object(ref.key())
                    .build());
            return true;
        } catch (Exception e) {
            if (e instanceof ErrorResponseException errorResponse
                    && "NoSuchKey".equals(errorResponse.errorResponse().code()))
                return false;
            throw failure(e);
        }
    }

    @Override
    public void delete(ObjectRef ref) {
        try {
            client(ref.region()).removeObject(RemoveObjectArgs.builder()
                    .bucket(ref.bucket())
                    .object(ref.key())
                    .build());
        } catch (Exception e) {
            throw failure("Failed to delete object from MinIO", e);
        }
    }

    private MinioClient client(String region) {
        // Shared client: owned and closed by MinioConfig, never by this call site.
        return minioConfig.getClient(region);
    }

    /**
     * Translates a failed conditional write: an existing key is the contract's
     * {@link ObjectAlreadyExistsException} so the caller can allocate a fresh asset id, while every
     * other failure keeps the transient/permanent classification.
     */
    private static RuntimeException putFailure(String message, ObjectRef ref, Exception cause) {
        if (isPreconditionFailed(cause))
            return new ObjectAlreadyExistsException(
                    "the object already exists: " + ref.region() + "/" + ref.bucket() + "/" + ref.key());
        return failure(message, cause);
    }

    private static boolean isPreconditionFailed(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ErrorResponseException errorResponse) {
                if (errorResponse.errorResponse() != null
                        && "PreconditionFailed".equals(errorResponse.errorResponse().code()))
                    return true;
                if (errorResponse.response() != null && errorResponse.response().code() == 412)
                    return true;
            }
        }
        return false;
    }

    /**
     * Classifies the Minio failure: transient transport and server failures become
     * {@link RecoverableObjectStoreException} so a worker can retry them; permanent failures stay a
     * plain {@link RuntimeException} with the original cause.
     */
    private static RuntimeException failure(String message, Exception cause) {
        return isTransient(cause)
                ? new RecoverableObjectStoreException(message, cause)
                : new RuntimeException(message, cause);
    }

    private static RuntimeException failure(Exception cause) {
        return isTransient(cause)
                ? new RecoverableObjectStoreException(cause.toString(), cause)
                : new RuntimeException(cause);
    }

    /** Whether the failure is transient enough to retry. */
    private static boolean isTransient(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof IOException
                    || cause instanceof InsufficientDataException
                    || cause instanceof InvalidResponseException
                    || cause instanceof InternalException
                    || cause instanceof ServerException) {
                return true;
            }
            if (cause instanceof ErrorResponseException errorResponse) {
                var response = errorResponse.response();
                if (response != null && response.code() >= 500)
                    return true;
            }
        }
        return false;
    }
}
