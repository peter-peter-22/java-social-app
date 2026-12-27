--liquibase formatted sql

--changeset social:1
-- The upload id is the one identity of the media upload: the media permission claims it and the
-- media upload row's primary key is it. The receipt binds it to the owner and purpose; there is no
-- separate upload key and no separate permission id.
create table if not exists upload_receipt (
    id uuid primary key,
    owner_id uuid not null references social_user (id) on delete cascade,
    purpose varchar(32) not null,
    upload_id uuid not null unique,
    source_content_type varchar(127) not null,
    source_extension varchar(20) not null,
    status varchar(16) not null,
    expires_at timestamptz not null,
    created_at timestamptz not null,
    confirmed_at timestamptz,
    constraint upload_receipt_purpose check (
        purpose in ('POST_IMAGE', 'POST_VIDEO', 'PROFILE_PICTURE', 'PROFILE_BANNER')),
    constraint upload_receipt_status check (status in ('ISSUED', 'CONFIRMED')),
    constraint upload_receipt_confirmation check (
        (status = 'ISSUED' and confirmed_at is null) or
        (status = 'CONFIRMED' and confirmed_at is not null))
);

create index if not exists upload_receipt_owner on upload_receipt (owner_id);

create table if not exists media_attachment (
    upload_id uuid primary key,
    receipt_id uuid not null unique references upload_receipt (id),
    display_format varchar(16) not null,
    original_version varchar(20) not null,
    original_delivery_protocol varchar(20) not null,
    original_content_type varchar(127) not null,
    original_extension varchar(20) not null,
    original_transformation_name varchar(50),
    original_transformation_version_id uuid,
    original_width int not null,
    original_height int not null,
    original_duration_ms bigint,
    constraint media_attachment_display_format check (display_format in ('IMAGE', 'VIDEO', 'GIF')),
    constraint media_attachment_protocol check (
        original_delivery_protocol in ('IMAGE', 'VIDEO', 'HLS_CMAF')),
    constraint media_attachment_metadata check (
        original_width > 0 and original_height > 0 and
        ((original_delivery_protocol = 'IMAGE' and original_duration_ms is null) or
         (original_delivery_protocol in ('VIDEO', 'HLS_CMAF') and original_duration_ms > 0))),
    constraint media_attachment_display_matches_protocol check (
        (display_format = 'IMAGE' and original_delivery_protocol = 'IMAGE') or
        (display_format in ('VIDEO', 'GIF') and original_delivery_protocol in ('VIDEO', 'HLS_CMAF'))),
    constraint media_attachment_source_transformation check (
        (original_transformation_name is null and original_transformation_version_id is null) or
        (original_transformation_name is not null and original_transformation_version_id is not null))
);

create table if not exists media_attachment_variant (
    upload_id uuid not null references media_attachment (upload_id) on delete cascade,
    transformation_name varchar(50) not null,
    transformation_version_id uuid not null,
    asset_version varchar(20) not null,
    delivery_protocol varchar(20) not null,
    content_type varchar(127) not null,
    extension varchar(20) not null,
    width int not null,
    height int not null,
    duration_ms bigint,
    primary key (upload_id, transformation_name),
    constraint media_attachment_variant_protocol check (
        delivery_protocol in ('IMAGE', 'VIDEO', 'HLS_CMAF')),
    constraint media_attachment_variant_metadata check (
        width > 0 and height > 0 and
        ((delivery_protocol = 'IMAGE' and duration_ms is null) or
         (delivery_protocol in ('VIDEO', 'HLS_CMAF') and duration_ms > 0)))
);

-- Migration lookup: find every historical attachment that pinned a transformation version.
create index if not exists media_attachment_variant_transformation
    on media_attachment_variant (transformation_name, transformation_version_id);

create table if not exists post_attachment (
    post_id uuid not null references post (id) on delete cascade,
    position int not null,
    upload_id uuid not null unique references media_attachment (upload_id),
    primary key (post_id, position),
    constraint post_attachment_position check (position >= 0)
);

alter table user_profile add column if not exists profile_picture_upload_id uuid
    references media_attachment (upload_id);
alter table user_profile add column if not exists profile_banner_upload_id uuid
    references media_attachment (upload_id);

create unique index if not exists user_profile_picture_unique
    on user_profile (profile_picture_upload_id);
create unique index if not exists user_profile_banner_unique
    on user_profile (profile_banner_upload_id);

--rollback alter table user_profile drop column if exists profile_banner_upload_id;
--rollback alter table user_profile drop column if exists profile_picture_upload_id;
--rollback drop table if exists post_attachment;
--rollback drop table if exists media_attachment_variant;
--rollback drop table if exists media_attachment;
--rollback drop table if exists upload_receipt;
