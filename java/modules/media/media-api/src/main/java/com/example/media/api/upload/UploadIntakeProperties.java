package com.example.media.api.upload;

import org.jspecify.annotations.NullMarked;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * The upload intake limits ({@code media.upload}).
 *
 * <p>The multipart parser enforces {@link #maxFileSize()} and {@link #maxRequestSize()} while it
 * reads the request, before a controller sees the file. The upload use case checks the parsed
 * actual file size against the same {@link #maxFileSize()} cap again, so a caller that bypasses the
 * servlet parser cannot stage an arbitrarily large stream. The parser counts the bytes it actually
 * receives; a declared {@code Content-Length} or a client's {@code desiredBytes} is never trusted
 * as the size authority.</p>
 *
 * <p>{@link #fileSizeThreshold()} is where the parser switches from memory to a temporary file.
 * It keeps small uploads in memory without spooling a large video through heap.</p>
 */
@ConfigurationProperties(prefix = "media.upload")
@NullMarked
public record UploadIntakeProperties(
        @DefaultValue("250MB") DataSize maxFileSize,
        @DefaultValue("260MB") DataSize maxRequestSize,
        @DefaultValue("1MB") DataSize fileSizeThreshold
) {
    public UploadIntakeProperties {
        if (maxFileSize.toBytes() <= 0)
            throw new IllegalArgumentException("media.upload.max-file-size must be positive: " + maxFileSize);
        if (maxRequestSize.toBytes() < maxFileSize.toBytes())
            throw new IllegalArgumentException(
                    "media.upload.max-request-size must be at least max-file-size: "
                            + maxRequestSize + " < " + maxFileSize);
        if (fileSizeThreshold.toBytes() < 0)
            throw new IllegalArgumentException(
                    "media.upload.file-size-threshold must not be negative: " + fileSizeThreshold);
    }
}
