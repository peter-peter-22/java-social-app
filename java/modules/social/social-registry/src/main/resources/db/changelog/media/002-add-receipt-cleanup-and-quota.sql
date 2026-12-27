--liquibase formatted sql

--changeset social:1
alter table upload_receipt drop constraint if exists upload_receipt_confirmation;
alter table upload_receipt drop constraint if exists upload_receipt_status;
alter table upload_receipt add constraint upload_receipt_status check (
    status in ('ISSUED', 'READY', 'CONFIRMED', 'FAILED', 'EXPIRED'));
alter table upload_receipt add constraint upload_receipt_confirmation check (
    (status in ('ISSUED', 'READY', 'FAILED', 'EXPIRED') and confirmed_at is null) or
    (status = 'CONFIRMED' and confirmed_at is not null));
alter table upload_receipt add column if not exists media_deleted_at timestamptz;
create index if not exists upload_receipt_status_created on upload_receipt (status, created_at);
create index if not exists upload_receipt_owner_purpose_created on upload_receipt (owner_id, purpose, created_at);
create index if not exists upload_receipt_owner_created on upload_receipt (owner_id, created_at);

--rollback alter table upload_receipt drop column if exists media_deleted_at; drop index if exists upload_receipt_status_created; drop index if exists upload_receipt_owner_purpose_created; drop index if exists upload_receipt_owner_created; alter table upload_receipt drop constraint if exists upload_receipt_confirmation; alter table upload_receipt drop constraint if exists upload_receipt_status; alter table upload_receipt add constraint upload_receipt_status check (status in ('ISSUED', 'READY', 'CONFIRMED', 'FAILED')); alter table upload_receipt add constraint upload_receipt_confirmation check ((status in ('ISSUED', 'READY', 'FAILED') and confirmed_at is null) or (status = 'CONFIRMED' and confirmed_at is not null));
