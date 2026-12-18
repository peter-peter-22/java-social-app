--liquibase formatted sql

--changeset social:4
create table if not exists pending_registration (
    id uuid primary key default gen_random_uuid(),
    email varchar(320) not null unique,
    password_hash varchar(255) not null,
    username varchar(100) not null,
    handle varchar(40) not null unique,
    bio varchar(500),
    token_hash varchar(64) not null unique,
    expires_at timestamptz not null,
    created_at timestamptz not null default now()
);

create index if not exists pending_registration_token_hash on pending_registration (token_hash);
create index if not exists pending_registration_expires_at on pending_registration (expires_at);

--rollback drop table if exists pending_registration;

--changeset social:5
-- No production accounts need preservation: remove legacy unverified users and their tokens while
-- keeping verified accounts untouched. Unverified users can have no working sessions or OAuth links.
drop table if exists email_verification_token;

delete from auth_refresh_session s
using social_user u
where s.user_id = u.id and u.email_verified_at is null;

delete from oauth_account o
using social_user u
where o.user_id = u.id and u.email_verified_at is null;

delete from social_user u
where u.email_verified_at is null;

--rollback create table if not exists email_verification_token (id uuid primary key default gen_random_uuid(), user_id uuid not null references social_user (id), token_hash varchar(64) not null unique, expires_at timestamptz not null, consumed_at timestamptz, created_at timestamptz not null default now());