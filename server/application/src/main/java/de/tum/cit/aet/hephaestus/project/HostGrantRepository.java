package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface HostGrantRepository extends JpaRepository<HostGrant, UUID> {

    record OpenGrant(
            UUID id,
            HostKind hostKind,
            UUID teamId,
            String teamName,
            String workspaceSlug,
            String workspaceName,
            Instant issuedAt,
            Instant expiresAt) {}

    @WorkspaceAgnostic("An account lists only its own open grants across its workspaces")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.project.HostGrantRepository$OpenGrant(
            g.id, g.hostKind, t.id, t.name, w.workspaceSlug, w.displayName, g.createdAt, g.expiresAt)
        FROM HostGrant g
        JOIN ProjectTeam t ON t.id = g.teamId AND t.workspaceId = g.workspaceId
        JOIN Workspace w ON w.id = g.workspaceId
        WHERE g.accountId = :accountId AND g.revokedAt IS NULL AND g.expiresAt > :now AND t.removedAt IS NULL
        ORDER BY g.createdAt DESC, g.id DESC
        """)
    List<OpenGrant> listOpen(@Param("accountId") long accountId, @Param("now") Instant now);

    /**
     * Whether the grant still stands (ADR 0166 rule 5): it is neither revoked nor expired, its team is not removed, and
     * its account is still a member of that team. The account's own standing is the caller's check.
     */
    @Query("""
        SELECT COUNT(g) > 0 FROM HostGrant g
        JOIN ProjectTeamMember m ON m.teamId = g.teamId AND m.accountId = g.accountId AND m.workspaceId = g.workspaceId
        JOIN ProjectTeam t ON t.id = g.teamId AND t.workspaceId = g.workspaceId
        WHERE g.workspaceId = :workspaceId AND g.id = :grantId
          AND g.revokedAt IS NULL AND g.expiresAt > :now AND t.removedAt IS NULL
        """)
    boolean isStanding(
            @Param("workspaceId") long workspaceId, @Param("grantId") UUID grantId, @Param("now") Instant now);

    /** A host presents only its grant, and the grant names its workspace, so the lookup precedes any workspace. */
    @WorkspaceAgnostic("A host presents only its grant; the grant names its workspace (ADR 0166 rule 5)")
    Optional<HostGrant> findByTokenHash(String tokenHash);

    /** Ends one open grant; an ended or unknown grant stays as it is. */
    @Modifying
    @WorkspaceAgnostic("Both disconnect routes bind the grant ID to its authenticated owner")
    @Query("""
        UPDATE HostGrant g SET g.revokedAt = :at
        WHERE g.accountId = :accountId AND g.id = :grantId AND g.revokedAt IS NULL AND g.expiresAt > :at
        """)
    int revoke(@Param("accountId") long accountId, @Param("grantId") UUID grantId, @Param("at") Instant at);

    /**
     * Deletes up to {@code batch} grants that expired or were revoked before {@code before}; rows that another
     * transaction holds wait for a later run.
     */
    @Modifying
    @Transactional
    @WorkspaceAgnostic("The expiry sweep deletes the ended grants of every workspace")
    @Query(value = """
        DELETE FROM host_grant WHERE id IN (
            SELECT id FROM host_grant WHERE expires_at <= :before OR revoked_at <= :before
            LIMIT :batch FOR UPDATE SKIP LOCKED)
        """, nativeQuery = true)
    int deleteEndedBefore(@Param("before") Instant before, @Param("batch") int batch);

    @Modifying
    @WorkspaceAgnostic(
            "Signing out everywhere, a block or an account deletion ends the account's grants in every workspace")
    @Query("UPDATE HostGrant g SET g.revokedAt = :at WHERE g.accountId = :accountId AND g.revokedAt IS NULL")
    int revokeAllFor(@Param("accountId") long accountId, @Param("at") Instant at);
}
