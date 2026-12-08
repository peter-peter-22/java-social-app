--liquibase formatted sql

--changeset social:1
create table if not exists post (
    id uuid primary key,
    author_id uuid not null references social_user (id),
    kind varchar(16) not null,
    body varchar(5000) not null,
    reply_to_id uuid references post (id),
    root_id uuid references post (id),
    quoted_post_id uuid references post (id),
    visibility varchar(16) not null default 'PUBLIC',
    created_at timestamptz not null,
    constraint post_kind check (kind in ('ORIGINAL', 'REPLY', 'QUOTE')),
    constraint post_visibility check (visibility in ('PUBLIC', 'DELETED')),
    constraint post_body_length check (char_length(body) between 1 and 5000),
    constraint post_shape check (
        (kind = 'ORIGINAL' and reply_to_id is null and root_id is null and quoted_post_id is null) or
        (kind = 'REPLY' and reply_to_id is not null and root_id is not null and quoted_post_id is null) or
        (kind = 'QUOTE' and quoted_post_id is not null and reply_to_id is null and root_id is null)
    )
);

--rollback drop table if exists post;
