package com.example.social.contract.media;

/**
 * The supported delivery protocols as social exposes them. RAW uploads are intentionally absent:
 * they are not displayable attachments.
 */
public enum MediaDeliveryProtocol {
    IMAGE,
    VIDEO,
    HLS_CMAF;

    public boolean isImage() {
        return this == IMAGE;
    }

    public boolean isVideo() {
        return this == VIDEO || this == HLS_CMAF;
    }
}
