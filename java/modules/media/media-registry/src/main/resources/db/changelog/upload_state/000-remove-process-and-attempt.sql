--liquibase formatted sql

--changeset me:1
-- The upload records which permission produced it for the manifest; the process/attempt tables are
-- removed now that the first finalizing insert under an upload key is the only coordination needed.
alter table upload
    add column if not exists upload_permission_id uuid;

update upload u
set upload_permission_id = a.upload_permission_id
from upload_process p
join upload_attempt a on a.attempt_id = p.active_attempt_id
where p.upload_id = u.id
  and u.upload_permission_id is null;

alter table upload_process drop constraint if exists fk_upload_process_active_attempt;
drop table if exists upload_attempt;
drop table if exists upload_process;
drop table if exists upload_permission;

--rollback drop table if exists upload_permission; create table if not exists upload_process (upload_key varchar(100) primary key, active_attempt_id uuid, upload_id uuid references upload(id) on delete set null); create table if not exists upload_attempt (attempt_id uuid primary key default gen_random_uuid(), upload_key varchar(100) not null references upload_process(upload_key) on delete cascade, eager_transformation_names varchar(50)[], incoming_transformation_name varchar(50), original_asset_id uuid not null references stored_asset(id), created_at timestamptz not null default now(), status varchar(20) not null, finished_at timestamptz); alter table upload drop column if exists upload_permission_id;