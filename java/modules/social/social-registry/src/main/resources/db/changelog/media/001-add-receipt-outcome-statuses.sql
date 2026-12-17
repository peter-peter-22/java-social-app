--liquibase formatted sql

--changeset social:1
alter table upload_receipt drop constraint if exists upload_receipt_confirmation;
alter table upload_receipt drop constraint if exists upload_receipt_status;
alter table upload_receipt add constraint upload_receipt_status check (
    status in ('ISSUED', 'READY', 'CONFIRMED', 'FAILED'));
alter table upload_receipt add constraint upload_receipt_confirmation check (
    (status in ('ISSUED', 'READY', 'FAILED') and confirmed_at is null) or
    (status = 'CONFIRMED' and confirmed_at is not null));

--rollback alter table upload_receipt drop constraint if exists upload_receipt_confirmation; alter table upload_receipt drop constraint if exists upload_receipt_status; alter table upload_receipt add constraint upload_receipt_status check (status in ('ISSUED', 'CONFIRMED')); alter table upload_receipt add constraint upload_receipt_confirmation check ((status = 'ISSUED' and confirmed_at is null) or (status = 'CONFIRMED' and confirmed_at is not null));
