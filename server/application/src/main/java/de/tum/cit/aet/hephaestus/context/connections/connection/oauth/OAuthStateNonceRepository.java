package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository for {@link OAuthStateNonce}.
 *
 * <p>Each nonce names the workspace whose OAuth flow issued it, and the callback consumes it only with that workspace
 * bound ({@link #markConsumedInWorkspace}). See {@link OAuthStateNonceStore} for the consume semantics.
 */
@Repository
@Transactional(readOnly = true)
public interface OAuthStateNonceRepository extends JpaRepository<OAuthStateNonce, String> {
    Optional<OAuthStateNonce> findByNonceAndWorkspaceId(String nonce, long workspaceId);

    /** Issuing a nonce checks that it is unused. The nonce is the key, unique across every workspace. */
    @Override
    @WorkspaceAgnostic("Issuing a nonce checks that it is unused; the nonce is the key, unique across every workspace")
    boolean existsById(String nonce);

    @WorkspaceAgnostic(
            "An installation that no workspace has asks whether anyone is connecting; the answer names nobody")
    boolean existsByKindAndIssuedAtAfter(String kind, Instant issuedAfter);

    /**
     * Atomically claim a nonce. The {@code consumed_at IS NULL} guard ensures
     * exactly one caller wins even under concurrent OAuth callback floods (a
     * not-impossible scenario if a vendor retries the callback redirect). The
     * caller MUST treat a return of {@code 0} as "already consumed" — the
     * outer service maps that to a clear rejection.
     *
     * @return 1 if this caller flipped the row from unconsumed → consumed; 0 otherwise.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE oauth_state_nonce n SET consumed_at = :now
            WHERE n.nonce = :nonce AND n.consumed_at IS NULL
              AND n.workspace_id = :workspace AND n.kind = :kind AND n.issued_at = :issued
              AND n.actor_account_id = :actor
            """, nativeQuery = true)
    int markConsumedInWorkspace(
            @Param("nonce") String nonce,
            @Param("now") Instant now,
            @Param("workspace") long workspaceId,
            @Param("kind") String kind,
            @Param("issued") Instant issuedAt,
            @Param("actor") long actorAccountId);

    /**
     * For each kind the newest attempt of the workspace, if no callback used it. An older open one was superseded. Two attempts can
     * have the same second.
     */
    @Query("""
        SELECT n FROM OAuthStateNonce n
        WHERE n.workspaceId = :workspaceId AND n.consumedAt IS NULL AND n.issuedAt >= :since
          AND NOT EXISTS (
            SELECT 1 FROM OAuthStateNonce later
            WHERE later.workspaceId = :workspaceId AND later.kind = n.kind
              AND (later.issuedAt > n.issuedAt
                OR (later.issuedAt = n.issuedAt AND (later.consumedAt IS NOT NULL OR later.nonce > n.nonce))))
        ORDER BY n.kind
        """)
    List<OAuthStateNonce> findNewestUnconsumed(@Param("workspaceId") long workspaceId, @Param("since") Instant since);

    /** @return 0 if a callback used it first, or another request removed it */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            "DELETE FROM OAuthStateNonce n WHERE n.nonce = :nonce AND n.workspaceId = :workspaceId AND n.consumedAt IS NULL")
    int deleteUnconsumed(@Param("nonce") String nonce, @Param("workspaceId") long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        DELETE FROM OAuthStateNonce n
        WHERE n.workspaceId = :workspaceId AND n.kind = :kind AND n.actorAccountId = :actorAccountId
          AND n.issuedAt <= :until AND n.consumedAt IS NULL
        """)
    void deleteEarlierUnconsumed(
            @Param("workspaceId") long workspaceId,
            @Param("kind") String kind,
            @Param("actorAccountId") long actorAccountId,
            @Param("until") Instant until);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM OAuthStateNonce n WHERE n.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    /** Cleanup helper — drops rows older than the cutoff. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Retention prunes the expired nonces of every workspace")
    @Modifying
    @Query("DELETE FROM OAuthStateNonce n WHERE n.issuedAt < :cutoff")
    int deleteByIssuedAtBefore(@Param("cutoff") Instant cutoff);
}
