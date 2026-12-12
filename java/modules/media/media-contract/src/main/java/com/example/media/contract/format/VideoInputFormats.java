package com.example.media.contract.format;

import java.util.Set;

/**
 * The video formats this service accepts as transformation inputs.
 *
 * <p>This is deliberately narrower than everything ffmpeg can decode. Only the popular web video
 * containers are enabled. The worker maps its ffprobe demuxer names to these file types; the
 * contract carries no ffmpeg vocabulary.</p>
 */
public final class VideoInputFormats {

    public static final SupportedFileType MP4 = new SupportedFileType("mp4", "video/mp4");
    public static final SupportedFileType MOV = new SupportedFileType("mov", "video/quicktime");
    public static final SupportedFileType WEBM = new SupportedFileType("webm", "video/webm");
    public static final SupportedFileType GIF = new SupportedFileType("gif", "image/gif");

    /** The video upload policy: only these declared formats are accepted. */
    public static final FileTypePolicy SUPPORTED = new FileTypePolicy(Set.of(MP4, MOV, WEBM, GIF));

    private VideoInputFormats() {
    }

    /** Validates the declared extension/content-type pairing of a video upload. */
    public static SupportedFileType requireFile(String extension, String contentType) {
        return SUPPORTED.requireFile(extension, contentType);
    }
}
