--liquibase formatted sql

--changeset social:2
create table if not exists user_profile (
    user_id uuid primary key references social_user (id) on delete cascade,
    handle varchar(40) not null unique,
    username varchar(100) not null,
    bio varchar(500),
    constraint user_profile_handle_format check (handle ~ '^[a-z0-9][a-z0-9_]{2,39}$'),
    constraint user_profile_username_length check (char_length(username) between 1 and 100),
    constraint user_profile_bio_length check (bio is null or char_length(bio) <= 500)
);

create index if not exists user_profile_handle on user_profile (handle);

-- Existing credential rows have no profile data. Give them deterministic public defaults so posts
-- authored before this migration remain readable; new registrations always supply their own.
insert into user_profile (user_id, handle, username, bio)
select id, 'user_' || replace(id::text, '-', ''), 'User', null
from social_user
on conflict (user_id) do nothing;

--rollback drop table if exists user_profile;
