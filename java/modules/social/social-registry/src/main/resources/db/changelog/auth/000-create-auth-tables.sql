--liquibase formatted sql

--changeset social:1
create table if not exists auth_refresh_session (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references social_user (id),
    token_hash varchar(64) not null unique,
    expires_at timestamptz not null,
    revoked_at timestamptz,
    rotated_to uuid references auth_refresh_session (id),
    created_at timestamptz not null default now()
);

create index if not exists auth_refresh_session_token_hash on auth_refresh_session (token_hash);
create index if not exists auth_refresh_session_user_id on auth_refresh_session (user_id);

--rollback drop table if exists auth_refresh_session;

--changeset social:2
create table if not exists email_verification_token (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references social_user (id),
    token_hash varchar(64) not null unique,
    expires_at timestamptz not null,
    consumed_at timestamptz,
    created_at timestamptz not null default now()
);

create index if not exists email_verification_token_hash on email_verification_token (token_hash);

--rollback drop table if exists email_verification_token;

--changeset social:3
create table if not exists oauth_account (
    provider varchar(50) not null,
    provider_sub varchar(255) not null,
    user_id uuid not null references social_user (id),
    primary key (provider, provider_sub)
);

create index if not exists oauth_account_user_id on oauth_account (user_id);

--rollback drop table if exists oauth_account;
