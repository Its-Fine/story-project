package com.example.story.auth.repository;

import com.example.story.auth.entity.AuthSession;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AuthSessionRepository extends JpaRepository<AuthSession, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT session FROM AuthSession session WHERE session.id = :id")
    Optional<AuthSession> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT CASE WHEN COUNT(session) > 0 THEN true ELSE false END
            FROM AuthSession session
            WHERE session.id = :id
              AND (session.revokedAt IS NOT NULL OR session.expiresAt <= :now)
            """)
    boolean isRevokedOrExpired(@Param("id") UUID id, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AuthSession session
            SET session.revokedAt = :now, session.revocationReason = :reason
            WHERE session.familyId = :familyId AND session.revokedAt IS NULL
            """)
    int revokeActiveFamily(@Param("familyId") UUID familyId,
                           @Param("now") Instant now,
                           @Param("reason") String reason);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AuthSession session
            SET session.revokedAt = :now, session.revocationReason = :reason
            WHERE session.userId = :userId AND session.revokedAt IS NULL
            """)
    int revokeAllActiveForUser(@Param("userId") Long userId,
                               @Param("now") Instant now,
                               @Param("reason") String reason);
}
