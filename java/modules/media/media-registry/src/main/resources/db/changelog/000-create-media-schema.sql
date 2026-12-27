--liquibase formatted sql

--changeset media:schema-global-transformations
-- Global reference tables: explicit named transformations and their recorded versions are
-- replicated to every region and read from any region.
create table named_transformations (
    id uuid primary key default gen_random_uuid(),
    name varchar(50) not null unique,
    created_at timestamptz not null default now(),
    last_updated_at timestamptz not null default now(),
    current_version_id uuid
) locality global;

create table transformation_versions (
    id uuid primary key default gen_random_uuid(),
    named_transformation_id uuid not null references named_transformations(id),
    operations jsonb not null,
    created_at timestamptz not null default now(),
    unique (named_transformation_id, operations)
) locality global;

alter table named_transformations
    add constraint fk_named_transformation_current_version
    foreign key (current_version_id) references transformation_versions (id);

--changeset media:schema-regional-media
-- Regional by row media tables. The visible region column is the row's home region (defaulted by
-- gateway_region()); every composite key, unique constraint, and foreign key includes it, so the
-- constraints are local to the row's region. The upload primary key (id) is the single global
-- uniqueness check of a finalization.
create table stored_asset (
    region crdb_internal_region not null default gateway_region()::crdb_internal_region,
    id uuid not null,
    home_region varchar(50) not null,
    object_bucket varchar(50) not null,
    directory boolean not null,
    entry_point varchar(255) not null,
    extension varchar(20),
    content_type varchar(127) not null,
    created_at timestamptz not null default now(),
    bytes bigint not null,
    delivery_protocol varchar(20) not null,
    status varchar(20) not null,
    objects varchar(255)[] not null,
    primary key (region, id)
) locality regional by row as region;

-- The periodic cleanup scans one region, status, and registration range at a time. The region
-- prefix keeps the scan a local index range read.
create index stored_asset_status_created_at on stored_asset (region, status, created_at);

create table image_metadata (
    region crdb_internal_region not null default gateway_region()::crdb_internal_region,
    asset_id uuid not null,
    resolution_x integer not null,
    resolution_y integer not null,
    primary key (region, asset_id),
    foreign key (region, asset_id) references stored_asset (region, id) on delete cascade
) locality regional by row as region;

create table video_metadata (
    region crdb_internal_region not null default gateway_region()::crdb_internal_region,
    asset_id uuid not null,
    resolution_x integer not null,
    resolution_y integer not null,
    duration_milliseconds integer not null,
    primary key (region, asset_id),
    foreign key (region, asset_id) references stored_asset (region, id) on delete cascade
) locality regional by row as region;

create table upload (
    id uuid primary key,
    region crdb_internal_region not null default gateway_region()::crdb_internal_region,
    asset_id uuid not null,
    visibility varchar(20) not null default 'PUBLIC',
    created_at timestamptz not null default now(),
    incoming_transformation_version_id uuid references transformation_versions (id),
    unique (region, asset_id),
    -- Local unique so the variant's composite foreign key can reference the upload row.
    unique (region, id),
    foreign key (region, asset_id) references stored_asset (region, id)
) locality regional by row as region;

create index upload_incoming_transformation_version
    on upload (incoming_transformation_version_id);

create table variant (
    region crdb_internal_region not null default gateway_region()::crdb_internal_region,
    upload_id uuid not null,
    named_transformation_id uuid not null references named_transformations(id),
    transformation_version_id uuid not null references transformation_versions(id),
    created_at timestamptz not null default now(),
    asset_id uuid not null,
    primary key (region, upload_id, named_transformation_id),
    unique (region, asset_id),
    foreign key (region, upload_id) references upload (region, id),
    foreign key (region, asset_id) references stored_asset (region, id)
) locality regional by row as region;
