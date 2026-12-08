package com.example.social.contract.post;

/**
 * The two states a post can be in for now: {@link #PUBLIC} is readable, {@link #DELETED} is a
 * tombstone (the row stays, but reads treat it as missing). More states are added when the
 * product needs them.
 */
public enum PostVisibility {
    PUBLIC,
    DELETED
}
