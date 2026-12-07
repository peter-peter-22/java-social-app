--liquibase formatted sql

--changeset social:1
create table if not exists social_user (
    id uuid primary key default gen_random_uuid(),
    email varchar(320) not null unique,
    password_hash varchar(255),
    email_verified_at timestamptz,
    created_at timestamptz not null default now()
);

create index if not exists social_user_email on social_user (email);

--rollback drop table if exists social_user;
