package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("A pairing request precedes any workspace; only its approval names one team project (ADR 0175)")
public interface HostPairingRepository extends JpaRepository<HostPairing, UUID> {

    /** Stores a new request; nothing when another request, live or expired, holds the same code. */
    @Modifying
    @Query(value = """
        INSERT INTO host_pairing(
            id, code_hash, code_choices, code_challenge, host_kind, status, created_at, expires_at)
        VALUES (:id, :codeHash, :codeChoices, :challenge, :hostKind, 'PENDING', :createdAt, :expiresAt)
        ON CONFLICT (code_hash) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("codeHash") String codeHash,
            @Param("codeChoices") String codeChoices,
            @Param("challenge") String challenge,
            @Param("hostKind") String hostKind,
            @Param("createdAt") Instant createdAt,
            @Param("expiresAt") Instant expiresAt);

    @Query("""
        SELECT p FROM HostPairing p
        WHERE p.id = :id AND p.expiresAt > :now
          AND p.status = de.tum.cit.aet.hephaestus.project.HostPairing.Status.PENDING
        """)
    Optional<HostPairing> findPending(@Param("id") UUID id, @Param("now") Instant now);

    /** Deletes up to {@code batch} requests past their end; rows that another transaction holds wait for a later run. */
    @Modifying
    @Transactional
    @Query(value = """
        DELETE FROM host_pairing WHERE id IN (
            SELECT id FROM host_pairing WHERE expires_at <= :now LIMIT :batch FOR UPDATE SKIP LOCKED)
        """, nativeQuery = true)
    int deleteExpired(@Param("now") Instant now, @Param("batch") int batch);

    /**
     * Approves a pending request for one team project. The update locks the row and checks it again after the lock, so
     * of two approvals at once the second changes nothing.
     */
    @Modifying
    @Query("""
        UPDATE HostPairing p
        SET p.status = de.tum.cit.aet.hephaestus.project.HostPairing.Status.APPROVED,
            p.approvedAccountId = :accountId, p.workspaceId = :workspaceId, p.teamId = :teamId
        WHERE p.id = :id AND p.codeHash = :codeHash AND p.expiresAt > :now
          AND p.status = de.tum.cit.aet.hephaestus.project.HostPairing.Status.PENDING
        """)
    int approve(
            @Param("id") UUID id,
            @Param("codeHash") String codeHash,
            @Param("now") Instant now,
            @Param("accountId") long accountId,
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId);

    /**
     * Whether this account already approved the request with this code: a repeated approval of its own (a double
     * submit, or a retry after a lost response) is not a wrong code.
     */
    @Query("""
        SELECT COUNT(p) > 0 FROM HostPairing p
        WHERE p.id = :id AND p.codeHash = :codeHash AND p.approvedAccountId = :accountId
          AND p.status = de.tum.cit.aet.hephaestus.project.HostPairing.Status.APPROVED
        """)
    boolean isApprovedBy(@Param("id") UUID id, @Param("codeHash") String codeHash, @Param("accountId") long accountId);

    /**
     * Refuses a pending request, by the member's refusal or by a wrong pick: it is deleted, so the host's redemption
     * finds nothing.
     */
    @Modifying
    @Query("""
        DELETE FROM HostPairing p
        WHERE p.id = :id AND p.expiresAt > :now
          AND p.status = de.tum.cit.aet.hephaestus.project.HostPairing.Status.PENDING
        """)
    int refuse(@Param("id") UUID id, @Param("now") Instant now);

    /** Refuses the account's approved requests, so no grant can be redeemed after its sessions end. */
    @Modifying
    @Query("DELETE FROM HostPairing p WHERE p.approvedAccountId = :accountId")
    int deleteApprovedBy(@Param("accountId") long accountId);
}
