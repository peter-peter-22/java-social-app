package com.example.social.registry;

import com.example.cockroach_db.CockroachIntegrationTest;
import com.example.social.contract.post.Post;
import com.example.social.contract.post.PostId;
import com.example.social.contract.post.PostKind;
import com.example.social.contract.post.PostVisibility;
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
        var post = Post.original(PostId.generate(), author, "hello", createdAt);

        var stored = posts.createPost(post);

        assertThat(stored.id()).isEqualTo(post.id());
        assertThat(stored.authorId()).isEqualTo(author);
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
        var root = posts.createPost(Post.original(PostId.generate(), author, "root", Instant.now()));
        var reply = Post.reply(PostId.generate(), author, "reply", root.id(), root.id(), Instant.now());

        var stored = posts.createPost(reply);

        assertThat(stored.kind()).isEqualTo(PostKind.REPLY);
        assertThat(stored.replyToId()).isEqualTo(root.id());
        assertThat(stored.rootId()).isEqualTo(root.id());
        assertThat(posts.findPost(reply.id())).contains(stored);
    }
}
