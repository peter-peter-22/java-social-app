package com.example.social.contract.media;

/** Why an upload permission was issued. The purpose decides the allowed media and where it can attach. */
public enum UploadPurpose {
    POST_IMAGE,
    POST_VIDEO,
    PROFILE_PICTURE,
    PROFILE_BANNER;

    public boolean isPostAttachment() {
        return this == POST_IMAGE || this == POST_VIDEO;
    }

    public boolean isProfileMedia() {
        return this == PROFILE_PICTURE || this == PROFILE_BANNER;
    }
}
