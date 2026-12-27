package com.example.media.registry.upload;

import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

@NullMarked
public interface UploadCrudRepository extends JpaRepository<UploadEntity, UUID> {
}
