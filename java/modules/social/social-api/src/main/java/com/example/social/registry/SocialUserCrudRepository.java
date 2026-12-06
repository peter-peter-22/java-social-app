package com.example.social.registry;

import org.jspecify.annotations.NullMarked;

import java.util.Optional;
import java.util.UUID;

/**
 * The user rows: lookup by normalized email and by id. Normalization (lowercase + trim) happens
 * in the service, never here, so every caller shares one rule.
 */
@NullMarked
interface SocialUserCrudRepository extends org.springframework.data.jpa.repository.JpaRepository<SocialUserEntity, UUID> {
    Optional<SocialUserEntity> findByEmail(String email);
}
