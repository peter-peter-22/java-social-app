package com.example.media.client;

import com.example.media.contract.upload.UploadAttemptStatus;
import com.example.media.json.MediaJson;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/**
 * The client facade of the media service web API: uploads images, videos, and raw files, reads originals and variants, and
 * polls the status of queued uploads. This is what the end-to-end test drives the stack with. The
 * wire format is the shared media JSON shape ({@code media-json}).
 *
 * <p>Uses the shared Spring {@link RestClient}. Error answers are thrown as
 * {@link org.springframework.web.client.RestClientResponseException} by the standard RestClient
 * behavior; a missing upload on read is therefore a 404 exception.</p>
 */
@NullMarked
public final class MediaClient {

    /**
     * The JSON body part of an upload; the same shape for every media kind and the same shape as the
     * server's request DTO. {@code permission} is the raw token the admin issued for this upload:
     * when it is present, its stored constraints are authoritative and the request must match them.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UploadRequest(
            @Nullable String permission,
            @Nullable String uploadKey,
            @Nullable String extension,
            @Nullable String desiredContentType,
            @Nullable Integer desiredBytes,
            @Nullable List<String> eagerTransformations,
            @Nullable String incomingTransformation,
            @Nullable Boolean async
    ) {
    }

    /** The accepted upload: {@code async} is true when the transformations are queued. */
    public record UploadResult(String uploadKey, Instant createdAt, boolean async, @Nullable String version) {
    }

    /** The status of the key's active upload attempt. */
    public record UploadStatus(String uploadKey, UploadAttemptStatus status, @Nullable String version) {
    }

    /**
     * The download credential for a private read: the {@code e}, {@code s}, and {@code k} query
     * parameters. The upload version travels separately as the last path segment of the read URL.
     */
    public record DownloadCredential(long expires, String signature, String keyId) {
    }

    /** A downloaded file: the content type and the stored bytes. */
    public record DownloadedImage(String contentType, String fileName, byte[] content) {
    }

    private final RestClient restClient;
    private final JsonMapper jsonMapper = MediaJson.create();

    public MediaClient(RestClient.Builder builder, String baseUrl) {
        this.restClient = builder
                .baseUrl(baseUrl)
                // The bodies travel in the shared media JSON shape, like the production adapters;
                // the defaults add the byte-array and multipart converters the reads and uploads use.
                .configureMessageConverters(converters -> converters
                        .registerDefaults()
                        .withJsonConverter(new JacksonJsonHttpMessageConverter(MediaJson.create())))
                .build();
    }

    /** Uploads an image file with its JSON body part; blocking uploads are finalized when this returns. */
    public UploadResult uploadImage(
            UploadRequest request,
            byte[] content,
            String fileName,
            String contentType
    ) {
        return upload("/api/upload/image", request, content, fileName, contentType);
    }

    /**
     * Uploads a video file with its JSON body part. The contract is the image one: the named
     * transformations decide the encoding, and the async flag decides whether the upload is
     * finalized before the call returns.
     */
    public UploadResult uploadVideo(
            UploadRequest request,
            byte[] content,
            String fileName,
            String contentType
    ) {
        return upload("/api/upload/video", request, content, fileName, contentType);
    }

    /** Uploads opaque bytes synchronously; transformations and async processing are not supported. */
    public UploadResult uploadRaw(
            UploadRequest request, byte[] content, String fileName, String contentType) {
        return upload("/api/upload/raw", request, content, fileName, contentType);
    }

    /** Reads a raw original at its cache version. The extension is cosmetic. */
    public DownloadedImage readRawOriginal(String uploadKey, String extension, String version) {
        return readRawOriginal(uploadKey, extension, version, null);
    }

    /** Reads a raw original, optionally with a private-upload download credential. */
    public DownloadedImage readRawOriginal(
            String uploadKey, String extension, String version, @Nullable DownloadCredential credential) {
        return read("/api/get/raw/%s/%s.%s".formatted(uploadKey, version, extension), credential);
    }

    private UploadResult upload(
            String path,
            UploadRequest request,
            byte[] content,
            String fileName,
            String contentType
    ) {
        var jsonHeaders = new HttpHeaders();
        jsonHeaders.setContentType(MediaType.APPLICATION_JSON);
        var fileHeaders = new HttpHeaders();
        fileHeaders.setContentType(MediaType.parseMediaType(contentType));

        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("body", new HttpEntity<>(writeJson(request), jsonHeaders));
        parts.add("file", new HttpEntity<>(new NamedByteArrayResource(content, fileName), fileHeaders));

        return restClient.post()
                .uri(path)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(parts)
                .retrieve()
                .body(UploadResult.class);
    }

    /**
     * Reads the original file of an upload at one cache version. The version and the extension are
     * path segments; the extension is cosmetic, like on the server.
     */
    public DownloadedImage readOriginal(String uploadKey, String extension, String version) {
        return readOriginal(uploadKey, extension, version, null);
    }

    /**
     * Reads the original file, optionally with the download credential a private upload requires. A
     * public read ignores the credential; the version is then only a cache key.
     */
    public DownloadedImage readOriginal(
            String uploadKey,
            String extension,
            String version,
            @Nullable DownloadCredential credential
    ) {
        return read("/api/get/image/%s/%s.%s".formatted(uploadKey, version, extension), credential);
    }

    /** Reads the named variant of an upload at one cache version; the extension is cosmetic. */
    public DownloadedImage readVariant(
            String uploadKey,
            String transformation,
            String extension,
            String version
    ) {
        return readVariant(uploadKey, transformation, extension, version, null);
    }

    /** Reads the named variant, optionally with the download credential a private upload requires. */
    public DownloadedImage readVariant(
            String uploadKey,
            String transformation,
            String extension,
            String version,
            @Nullable DownloadCredential credential
    ) {
        return read("/api/get/image/%s/%s/%s.%s".formatted(uploadKey, transformation, version, extension),
                credential);
    }

    /** Reads the original file of a video upload at one cache version; the extension is cosmetic. */
    public DownloadedImage readVideo(String uploadKey, String extension, String version) {
        return readVideo(uploadKey, extension, version, null);
    }

    /** Reads the original video file, optionally with the download credential a private upload requires. */
    public DownloadedImage readVideo(
            String uploadKey,
            String extension,
            String version,
            @Nullable DownloadCredential credential
    ) {
        return read("/api/get/video/%s/%s.%s".formatted(uploadKey, version, extension), credential);
    }

    /** Reads the named variant of a video upload at one cache version. */
    public DownloadedImage readVideoVariant(
            String uploadKey,
            String transformation,
            String extension,
            String version
    ) {
        return readVideoVariant(uploadKey, transformation, extension, version, null);
    }

    /** Reads the named video variant, optionally with the download credential a private upload requires. */
    public DownloadedImage readVideoVariant(
            String uploadKey,
            String transformation,
            String extension,
            String version,
            @Nullable DownloadCredential credential
    ) {
        return read("/api/get/video/%s/%s/%s.%s".formatted(uploadKey, transformation, version, extension),
                credential);
    }

    /**
     * Reads one object of the named image variant by its path relative to the variant, such as
     * {@code default.jpg}. The relative path keeps the file extension, which is part of the object's
     * name rather than a cosmetic suffix.
     */
    public DownloadedImage readVariantFile(
            String uploadKey,
            String transformation,
            String version,
            String relativePath
    ) {
        return readVariantFile(uploadKey, transformation, version, relativePath, null);
    }

    /** Reads one object of the named image variant, optionally with the credential of a private upload. */
    public DownloadedImage readVariantFile(
            String uploadKey,
            String transformation,
            String version,
            String relativePath,
            @Nullable DownloadCredential credential
    ) {
        return read("/api/get/image/%s/%s/%s/%s".formatted(uploadKey, transformation, version, relativePath),
                credential);
    }

    /**
     * Reads one object of the named video variant by its path relative to the variant, such as
     * {@code var-1080p/index.m3u8} or {@code var-1080p/segment-0.m4s}. An HLS player resolves those
     * paths relative to the URL of the master playlist.
     */
    public DownloadedImage readVideoVariantFile(
            String uploadKey,
            String transformation,
            String version,
            String relativePath
    ) {
        return readVideoVariantFile(uploadKey, transformation, version, relativePath, null);
    }

    /** Reads one object of the named video variant, optionally with the credential of a private upload. */
    public DownloadedImage readVideoVariantFile(
            String uploadKey,
            String transformation,
            String version,
            String relativePath,
            @Nullable DownloadCredential credential
    ) {
        return read("/api/get/video/%s/%s/%s/%s".formatted(uploadKey, transformation, version, relativePath),
                credential);
    }

    /** Polls the status of the key's active upload attempt. */
    public UploadStatus uploadStatus(String uploadKey) {
        return restClient.get()
                .uri("/api/upload/status/%s".formatted(uploadKey))
                .retrieve()
                .body(UploadStatus.class);
    }

    private DownloadedImage read(String path, @Nullable DownloadCredential credential) {
        var response = restClient.get()
                .uri(path + query(credential))
                .retrieve()
                .toEntity(byte[].class);
        var contentType = response.getHeaders().getContentType();
        var disposition = response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        return new DownloadedImage(
                contentType == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : contentType.toString(),
                fileNameOf(disposition),
                response.getBody());
    }

    /** Builds the {@code e}, {@code s}, {@code k} query string of the credential, or an empty string. */
    private static String query(@Nullable DownloadCredential credential) {
        if (credential == null)
            return "";
        return "?e=%d&s=%s&k=%s".formatted(
                credential.expires(), encode(credential.signature()), encode(credential.keyId()));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** Parses the file name of a {@code inline; filename="..."} disposition header. */
    private static String fileNameOf(@Nullable String contentDisposition) {
        if (contentDisposition == null)
            return "";
        var marker = "filename=\"";
        var start = contentDisposition.indexOf(marker);
        if (start < 0)
            return "";
        var end = contentDisposition.indexOf('"', start + marker.length());
        return end < 0 ? "" : contentDisposition.substring(start + marker.length(), end);
    }

    private byte[] writeJson(Object body) {
        return jsonMapper.writeValueAsBytes(body);
    }

    /** A byte array that carries a file name for the multipart part. */
    private static final class NamedByteArrayResource extends ByteArrayResource {
        private final String fileName;

        NamedByteArrayResource(byte[] bytes, String fileName) {
            super(bytes);
            this.fileName = fileName;
        }

        @Override
        public String getFilename() {
            return fileName;
        }
    }
}
