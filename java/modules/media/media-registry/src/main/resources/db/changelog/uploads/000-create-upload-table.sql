--liquibase formatted sql

--changeset me:1
-- The upload id is the identity of the finalized upload and the primary key of its row: it is
-- generated when the permission is issued (or at the upload start without a permission), carried
-- through the job context, and inserted here by the finalize. There is no client-chosen upload key
-- and no permission link; the primary key is the one global uniqueness check of a finalization.
create table if not exists upload (
    id uuid primary key,
    asset_id uuid not null unique references stored_asset(id),
    visibility varchar(20) not null default 'PUBLIC',
    created_at timestamptz not null default now()
);

--rollback drop table if exists upload;