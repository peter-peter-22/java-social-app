package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.contract.post.OriginalPost;
import com.example.social.contract.post.PostId;
import com.example.social.contract.post.PostKind;
import com.example.social.contract.post.PostVisibility;
import com.example.social.contract.post.QuotePost;
import com.example.social.contract.post.ReplyPost;
import com.example.social.contract.port.PostRegistry;
import com.example.social.contract.user.UserId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class PostRegistryIT extends CockroachIntegrationTest {

    @Autowired
    private PostRegistry posts;
    @Autowired
    private SocialUserStore users;
    @Autowired
    private PostCrudRepository postCrudRepository;

    @Test
    void createAndFindAPublicPost() {
        var author = new UserId(users.create("poster@example.com", "hash").getId());
        var createdAt = Instant.now();
        var post = new OriginalPost(PostId.generate(), author, "hello", PostVisibility.PUBLIC, createdAt);

        var stored = posts.createPost(post);

        assertThat(stored.id()).isEqualTo(post.id());
        assertThat(stored.authorId()).isEqualTo(author);
        assertThat(stored).isInstanceOf(OriginalPost.class);
        assertThat(stored.kind()).isEqualTo(PostKind.ORIGINAL);
        assertThat(stored.text()).isEqualTo("hello");
        assertThat(stored.visibility()).isEqualTo(PostVisibility.PUBLIC);
        assertThat(stored.createdAt()).isEqualTo(createdAt);
        assertThat(posts.findPost(post.id())).contains(stored);
    }

    @Test
    void aDeletedPostIsNotFound() {
        var author = new UserId(users.create("grace@example.com", "hash").getId());
        var id = PostId.generate();
        postCrudRepository.saveAndFlush(PostEntity.builder()
                .id(id.value())
                .authorId(author.value())
                .kind(PostKind.ORIGINAL)
                .text("gone")
                .visibility(PostVisibility.DELETED)
                .createdAt(Instant.now())
                .build());

        assertThat(posts.findPost(id)).isEmpty();
    }

    @Test
    void aReplyKeepsItsPointers() {
        var author = new UserId(users.create("linus@example.com", "hash").getId());
        var root = posts.createPost(
                new OriginalPost(PostId.generate(), author, "root", PostVisibility.PUBLIC, Instant.now()));
        var reply = new ReplyPost(PostId.generate(), author, "reply", root.id(), root.id(),
                PostVisibility.PUBLIC, Instant.now());

        var stored = posts.createPost(reply);

        assertThat(stored).isInstanceOfSatisfying(ReplyPost.class, storedReply -> {
            assertThat(storedReply.replyToId()).isEqualTo(root.id());
            assertThat(storedReply.rootId()).isEqualTo(root.id());
        });
        assertThat(stored.kind()).isEqualTo(PostKind.REPLY);
        assertThat(posts.findPost(reply.id())).contains(stored);
    }

    @Test
    void aQuoteKeepsTheQuotedPost() {
        var author = new UserId(users.create("quoter@example.com", "hash").getId());
        var quoted = posts.createPost(
                new OriginalPost(PostId.generate(), author, "quoted", PostVisibility.PUBLIC, Instant.now()));
        var quote = new QuotePost(PostId.generate(), author, "look", quoted.id(), PostVisibility.PUBLIC,
                Instant.now());

        var stored = posts.createPost(quote);

        assertThat(stored).isInstanceOfSatisfying(QuotePost.class, storedQuote ->
                assertThat(storedQuote.quotedPostId()).isEqualTo(quoted.id()));
        assertThat(stored.kind()).isEqualTo(PostKind.QUOTE);
        assertThat(posts.findPost(quote.id())).contains(stored);
    }
}
