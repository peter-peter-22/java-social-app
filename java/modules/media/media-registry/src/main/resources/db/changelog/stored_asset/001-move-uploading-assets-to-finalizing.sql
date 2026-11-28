--liquibase formatted sql

--changeset me:2
-- Assets are registered in the finalizing state; the old uploading state is gone.
update stored_asset set status = 'FINALIZING' where status = 'UPLOADING';

--rollback update stored_asset set status = 'UPLOADING' where status = 'FINALIZING';
