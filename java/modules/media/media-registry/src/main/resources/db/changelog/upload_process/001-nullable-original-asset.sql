--liquibase formatted sql

--changeset me:1
-- The periodic asset cleanup deletes the registration of an asset whose upload never finished
-- finalizing. The attempt row is the history of the upload key and stays, so its reference to the
-- original asset is cleared by the foreign key instead of blocking the deletion.
alter table upload_attempt
    alter column original_asset_id drop not null;

alter table upload_attempt
    drop constraint if exists upload_attempt_original_asset_id_fkey;

alter table upload_attempt
    add constraint upload_attempt_original_asset_id_fkey
    foreign key (original_asset_id) references stored_asset (id) on delete set null;

--rollback alter table upload_attempt drop constraint if exists upload_attempt_original_asset_id_fkey; alter table upload_attempt add constraint upload_attempt_original_asset_id_fkey foreign key (original_asset_id) references stored_asset (id); alter table upload_attempt alter column original_asset_id set not null;
