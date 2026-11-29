--liquibase formatted sql

--changeset me:1
-- The periodic asset cleanup reads the oldest assets of one status on every cycle. The status
-- prefix keeps that read an index range scan, so the cycle cost does not grow with the table.
create index if not exists stored_asset_status_created_at on stored_asset (status, created_at);

--rollback drop index if exists stored_asset_status_created_at;
