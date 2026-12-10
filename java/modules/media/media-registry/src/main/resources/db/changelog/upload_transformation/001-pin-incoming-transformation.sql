--liquibase formatted sql

--changeset media:incoming-transformation-version
-- The transformation that produced the main asset, when an incoming transformation was requested.
-- Nullable so untransformed originals and rows created before this migration stay valid.
alter table upload add column if not exists incoming_transformation_version_id uuid
    references transformation_versions (id);

create index if not exists upload_incoming_transformation_version
    on upload (incoming_transformation_version_id);

--rollback drop index if exists upload_incoming_transformation_version;
--rollback alter table upload drop column if exists incoming_transformation_version_id;
