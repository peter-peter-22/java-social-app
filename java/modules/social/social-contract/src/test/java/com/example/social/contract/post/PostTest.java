package com.example.social.contract.post;

import com.example.social.contract.user.UserId;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

/**
 * The three post forms and their invariants. Each form owns its pointer rule, so the shape is
 * enforced by construction: there is no shared record with nullable pointers to validate, and no
 * legal-looking way to build a reply without a parent.
 */
class PostTest {

    private static final PostId ID = new PostId(UUID.randomUUID());
    private static final PostId OTHER_ID = new PostId(UUID.randomUUID());
    private static final UserId AUTHOR = new UserId(UUID.randomUUID());
    private static final Instant CREATED_AT = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void eachFormReportsItsKind() {
        assertThat(original("hello").kind()).isEqualTo(PostKind.ORIGINAL);
        assertThat(reply("hello").kind()).isEqualTo(PostKind.REPLY);
        assertThat(quote("hello").kind()).isEqualTo(PostKind.QUOTE);
    }

    @Test
    void nullTextIsRejected() {
        assertThatNullPointerException().isThrownBy(() -> original(null));
        assertThatNullPointerException().isThrownBy(() -> reply(null));
        assertThatNullPointerException().isThrownBy(() -> quote(null));
    }

    @Test
    void blankTextIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> original(" \n\t"))
                .withMessageContaining("blank");
        assertThatIllegalArgumentException().isThrownBy(() -> reply(" "))
                .withMessageContaining("blank");
        assertThatIllegalArgumentException().isThrownBy(() -> quote(""))
                .withMessageContaining("blank");
    }

    @Test
    void textAtTheLimitIsAccepted() {
        var longest = "x".repeat(Post.MAX_TEXT_LENGTH);

        assertThat(original(longest).text()).isEqualTo(longest);
        assertThat(reply(longest).text()).isEqualTo(longest);
        assertThat(quote(longest).text()).isEqualTo(longest);
    }

    @Test
    void textLongerThanTheLimitIsRejected() {
        var tooLong = "x".repeat(Post.MAX_TEXT_LENGTH + 1);

        assertThatIllegalArgumentException().isThrownBy(() -> original(tooLong))
                .withMessageContaining(String.valueOf(Post.MAX_TEXT_LENGTH));
        assertThatIllegalArgumentException().isThrownBy(() -> reply(tooLong))
                .withMessageContaining(String.valueOf(Post.MAX_TEXT_LENGTH));
        assertThatIllegalArgumentException().isThrownBy(() -> quote(tooLong))
                .withMessageContaining(String.valueOf(Post.MAX_TEXT_LENGTH));
    }

    @Test
    void theCommonFieldsAreRequired() {
        assertThatNullPointerException().isThrownBy(() ->
                new OriginalPost(null, AUTHOR, "hello", PostVisibility.PUBLIC, CREATED_AT));
        assertThatNullPointerException().isThrownBy(() ->
                new OriginalPost(ID, null, "hello", PostVisibility.PUBLIC, CREATED_AT));
        assertThatNullPointerException().isThrownBy(() ->
                new OriginalPost(ID, AUTHOR, "hello", null, CREATED_AT));
        assertThatNullPointerException().isThrownBy(() ->
                new OriginalPost(ID, AUTHOR, "hello", PostVisibility.PUBLIC, null));
    }

    @Test
    void aReplyNeedsItsParentAndItsRoot() {
        assertThatNullPointerException().isThrownBy(() ->
                new ReplyPost(ID, AUTHOR, "hello", null, OTHER_ID, PostVisibility.PUBLIC, CREATED_AT));
        assertThatNullPointerException().isThrownBy(() ->
                new ReplyPost(ID, AUTHOR, "hello", OTHER_ID, null, PostVisibility.PUBLIC, CREATED_AT));
    }

    @Test
    void aQuoteNeedsTheQuotedPost() {
        assertThatNullPointerException().isThrownBy(() ->
                new QuotePost(ID, AUTHOR, "hello", null, PostVisibility.PUBLIC, CREATED_AT));
    }

    private static OriginalPost original(String text) {
        return new OriginalPost(ID, AUTHOR, text, PostVisibility.PUBLIC, CREATED_AT);
    }

    private static ReplyPost reply(String text) {
        return new ReplyPost(ID, AUTHOR, text, OTHER_ID, OTHER_ID, PostVisibility.PUBLIC, CREATED_AT);
    }

    private static QuotePost quote(String text) {
        return new QuotePost(ID, AUTHOR, text, OTHER_ID, PostVisibility.PUBLIC, CREATED_AT);
    }
}
