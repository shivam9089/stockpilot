package com.stockpilot.invite;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface InviteRepository extends JpaRepository<Invite, Long> {

    @EntityGraph(attributePaths = "stores")
    @Query("select i from Invite i where i.acceptedAt is null and i.revokedAt is null and i.expiresAt > :now order by i.createdAt desc")
    List<Invite> findPending(Instant now);

    /** Root transactions only (token is the credential). Locked so a token can't be accepted twice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invite i where i.tokenHash = :hash")
    Optional<Invite> findForUpdate(String hash);

    @Query("select i from Invite i where i.tokenHash = :hash")
    Optional<Invite> findByTokenHash(String hash);

    @Modifying
    @Query("update Invite i set i.revokedAt = :now where i.email = :email and i.acceptedAt is null and i.revokedAt is null")
    int revokePendingFor(String email, Instant now);
}
