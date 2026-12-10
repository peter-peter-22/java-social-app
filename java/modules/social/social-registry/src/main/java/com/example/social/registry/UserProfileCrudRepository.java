package com.example.social.registry;

import org.jspecify.annotations.NullMarked;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/** The public profile rows: lookup by user id or by the normalized unique handle. */
@NullMarked
interface UserProfileCrudRepository extends JpaRepository<UserProfileEntity, UUID> {
    Optional<UserProfileEntity> findByHandle(String handle);
}
