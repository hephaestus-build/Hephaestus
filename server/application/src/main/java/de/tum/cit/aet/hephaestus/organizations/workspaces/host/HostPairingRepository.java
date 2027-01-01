package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic(
        "A pairing request precedes any workspace, and the session it opens covers every workspace (ADR 0175)")
@Transactional(readOnly = true)
public interface HostPairingRepository extends JpaRepository<HostPairing, UUID> {

    record RedemptionCandidate(
            HostPairing.Status status,
            String codeChallenge,
            @Nullable Long accountId) {}

    /** Reads the request without putting an unlocked pairing in the persistence context. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostPairingRepository$RedemptionCandidate(
            p.status, p.codeChallenge, p.approvedAccountId)
        FROM HostPairing p WHERE p.id = :id AND p.expiresAt > :now
        """)
    Optional<RedemptionCandidate> findLiveForRedemption(@Param("id") UUID id, @Param("now") Instant now);

    /** A wrong verifier refuses an approved request without taking any lock but the row's. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM host_pairing WHERE id = :id AND status = 'APPROVED'", nativeQuery = true)
    void refuseApproved(@Param("id") UUID id);

    /** The caller holds the approver's account first, then locks the approved row. */
    @Query(value = "SELECT * FROM host_pairing WHERE id = :id AND status = 'APPROVED' FOR UPDATE", nativeQuery = true)
    Optional<HostPairing> lockForRedemption(@Param("id") UUID id);

    /** Stores a new request; nothing when another request, live or expired, holds the same code. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO host_pairing(
            id, code_hash, code_choices, code_challenge, client_kind, device_label, status, created_at, expires_at)
        VALUES (:id, :codeHash, :codeChoices, :challenge, :clientKind, :deviceLabel, 'PENDING', :createdAt, :expiresAt)
        ON CONFLICT (code_hash) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("codeHash") String codeHash,
            @Param("codeChoices") String codeChoices,
            @Param("challenge") String challenge,
            @Param("clientKind") String clientKind,
            @Param("deviceLabel") String deviceLabel,
            @Param("createdAt") Instant createdAt,
            @Param("expiresAt") Instant expiresAt);

    @Query("""
        SELECT p FROM HostPairing p
        WHERE p.id = :id AND p.expiresAt > :now
          AND p.status = de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostPairing.Status.PENDING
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
     * Approves a pending request. The update locks the row and checks it again after the lock, so of two approvals at
     * once the second changes nothing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        UPDATE HostPairing p
        SET p.status = de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostPairing.Status.APPROVED,
            p.approvedAccountId = :accountId
        WHERE p.id = :id AND p.codeHash = :codeHash AND p.expiresAt > :now
          AND p.status = de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostPairing.Status.PENDING
        """)
    int approve(
            @Param("id") UUID id,
            @Param("codeHash") String codeHash,
            @Param("now") Instant now,
            @Param("accountId") long accountId);

    /**
     * Whether this account already approved the request with this code: a repeated approval of its own (a double
     * submit, or a retry after a lost response) is not a wrong code.
     */
    @Query("""
        SELECT COUNT(p) > 0 FROM HostPairing p
        WHERE p.id = :id AND p.codeHash = :codeHash AND p.approvedAccountId = :accountId
          AND p.status = de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostPairing.Status.APPROVED
        """)
    boolean isApprovedBy(@Param("id") UUID id, @Param("codeHash") String codeHash, @Param("accountId") long accountId);

    /**
     * Refuses a pending request, by the member's refusal or by a wrong pick: it is deleted, so the host's redemption
     * finds nothing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        DELETE FROM HostPairing p
        WHERE p.id = :id AND p.expiresAt > :now
          AND p.status = de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostPairing.Status.PENDING
        """)
    int refuse(@Param("id") UUID id, @Param("now") Instant now);

    /** Refuses the account's approved requests, so no grant can be redeemed after its sessions end. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM HostPairing p WHERE p.approvedAccountId = :accountId")
    int deleteApprovedBy(@Param("accountId") long accountId);
}
