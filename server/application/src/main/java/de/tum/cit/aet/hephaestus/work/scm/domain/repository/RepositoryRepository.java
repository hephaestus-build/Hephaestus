package de.tum.cit.aet.hephaestus.work.scm.domain.repository;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.workspace.MonitoredRepositoryScope;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository for Repository entities.
 *
 * <p>This repository contains only domain-agnostic queries for the work.scm domain.
 * Scope-filtered queries (those that join with RepositoryToMonitor or other consuming module
 * entities) belong in the consuming packages (activity, practices, etc.) to maintain
 * clean architecture boundaries.
 *
 * <p>Workspace-agnostic by design: provider-domain lookups (by native ID, full name) run
 * during sync flows that resolve the workspace later via {@code repository_to_monitor}
 * joins or {@code WorkspaceContext}. Direct entity load/save SQL is allowed by the
 * PK-only DML carve-out in {@code WorkspaceStatementInspector}.
 */
@org.springframework.stereotype.Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface RepositoryRepository extends JpaRepository<Repository, Long> {
    /** Every workspace's repositories. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    long count();

    /** Deletes every workspace's repositories. Only tests call it, to start from an empty mirror. */
    @Override
    @WorkspaceAgnostic("Deletes every workspace's mirror rows; only tests call it, to start from an empty mirror")
    void deleteAll();

    /**
     * A live workspace root keeps its canonical source until the transaction ends. Shared claims coexist with
     * other workspaces and ordinary mirror updates. They never wait behind deletion: a provider transaction can
     * already hold a work row that deletion needs.
     */
    @Query(value = "SELECT r.id FROM repository r WHERE r.id=:repositoryId FOR KEY SHARE NOWAIT", nativeQuery = true)
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<Long> acquireIndexClaim(@Param("repositoryId") long repositoryId);

    default void claimForIndex(long repositoryId) {
        if (acquireIndexClaim(repositoryId).isEmpty()) {
            throw new ObjectOptimisticLockingFailureException(Repository.class, repositoryId);
        }
    }

    /**
     * Fences source deletion against new workspace roots. NOWAIT also avoids a cycle with a caller's removed item
     * and an in-flight event that still sees the old monitor. A refused claim rolls the whole removal back.
     */
    @Query(value = "SELECT r.id FROM repository r WHERE r.id=:repositoryId FOR UPDATE NOWAIT", nativeQuery = true)
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<Long> acquireDeletionClaim(@Param("repositoryId") long repositoryId);

    /** One lock of a removal; {@code UnusedRepositories.lockForRemoval} takes them in their order. */
    @Query(
            value = "SELECT count(pg_advisory_xact_lock(hashtextextended("
                    + "'repository-removal:' || CAST(:repositoryId AS text), 0)))",
            nativeQuery = true)
    @Transactional(propagation = Propagation.MANDATORY)
    long acquireRemovalLock(@Param("repositoryId") long repositoryId);

    /** A repository by its full name on any provider. Only tests call it; production code also names the provider. */
    @WorkspaceAgnostic(
            "Reads a shared mirror row by name on any provider; only tests call it, to check what sync stored")
    Optional<Repository> findByNameWithOwner(String nameWithOwner);

    /** The mirrored repositories of one provider with these provider-stable ids. */
    @Query("SELECT r.id FROM Repository r WHERE r.providerId = :providerId AND r.nativeId IN :nativeIds ORDER BY r.id")
    List<Long> findIdsByProvider(@Param("providerId") long providerId, @Param("nativeIds") Set<Long> nativeIds);

    @EntityGraph(attributePaths = {"organization"})
    Optional<Repository> findByNativeIdAndProviderId(Long nativeId, Long providerId);

    @EntityGraph(attributePaths = {"organization"})
    Optional<Repository> findByNameWithOwnerAndProviderId(String nameWithOwner, Long providerId);

    /**
     * Finds a repository by ID with the organization eagerly fetched.
     * Used in backfill operations where the repository is passed across transaction boundaries.
     *
     * @param id the repository ID
     * @return the repository with organization loaded, or empty if not found
     */
    @Query("SELECT r FROM Repository r LEFT JOIN FETCH r.organization WHERE r.id = :id")
    Optional<Repository> findByIdWithOrganization(@Param("id") Long id);

    /**
     * Finds all repositories on a provider with the given prefix (owner/).
     * Used during installation operations for org login renames.
     */
    List<Repository> findByNameWithOwnerStartingWithIgnoreCaseAndProviderIdOrderByNativeIdAsc(
            String prefix, Long providerId);

    /**
     * Updates the last sync timestamp for a repository.
     * Used after successful issue sync to enable incremental sync on subsequent runs.
     *
     * @param id         the repository ID
     * @param lastSyncAt the timestamp to set
     */
    @WorkspaceAgnostic("GitLab sync stamps the shared mirror row of a repository it has just synced")
    @Transactional
    @Modifying
    @Query("UPDATE Repository r SET r.lastSyncAt = :lastSyncAt WHERE r.id = :id")
    void updateLastSyncAt(@Param("id") Long id, @Param("lastSyncAt") Instant lastSyncAt);

    /** A GitLab subgroup can take another group's path before the organization mirror catches up. */
    @Query("""
            SELECT r FROM Repository r
            WHERE r.providerId = :providerId AND r.organization.providerId = :providerId
            AND r.organization.nativeId = :orgNativeId AND LOWER(r.organization.login) = LOWER(:login)
        """)
    List<Repository> findAllByOrganizationAndProvider(
            @Param("login") String login, @Param("orgNativeId") long orgNativeId, @Param("providerId") long providerId);

    /** The repository path also names the owner before sync links the organization row. */
    @Query(value = """
        SELECT r.native_id FROM repository r
        LEFT JOIN organization org ON org.id = r.organization_id AND org.provider_id = r.provider_id
        WHERE r.provider_id = :providerId
          AND LOWER(:login) IN (LOWER(org.login), LOWER(split_part(r.name_with_owner, '/', 1)))
        ORDER BY r.native_id
        """, nativeQuery = true)
    List<Long> findNativeIdsByOrganizationLogin(@Param("login") String login, @Param("providerId") Long providerId);

    /**
     * Finds all repositories that match the workspace's monitored repo names.
     * Uses nameWithOwner to join with RepositoryToMonitor entries,
     * ensuring subgroup repos are included (not just top-level group repos).
     *
     * <p>Ordered because callers scan a CAPPED prefix of the result into agent context: an arbitrary plan
     * order would vary which repositories the review sees between runs over identical work.
     */
    @Query("""
        SELECT r FROM Repository r
        WHERE EXISTS (
            SELECT 1 FROM RepositoryToMonitor m
            WHERE m.workspaceId = :workspaceId AND m.nameWithOwner = r.nameWithOwner
                AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, r.nativeId, r.providerId) = true
        )
        ORDER BY r.nameWithOwner
        """)
    List<Repository> findAllByWorkspaceMonitors(@Param("workspaceId") Long workspaceId);

    @Query("""
        SELECT r FROM Repository r JOIN RepositoryToMonitor m ON m.nameWithOwner = r.nameWithOwner
        WHERE m.workspaceId = :workspaceId AND m.connectionId = :connectionId
            AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, r.nativeId, r.providerId) = true
        ORDER BY r.nameWithOwner
        """)
    List<Repository> findMonitoredOnConnection(long workspaceId, long connectionId);

    /** When the oldest issue or pull request that Hephaestus stores was created, for each repository that has one. */
    @Query("""
        SELECT r.id AS repositoryId, MIN(i.createdAt) AS since
        FROM Issue i JOIN i.repository r JOIN RepositoryToMonitor m ON m.nameWithOwner = r.nameWithOwner
        WHERE m.workspaceId = :workspaceId AND m.connectionId = :connectionId
            AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, r.nativeId, r.providerId) = true
            AND i.deletedAt IS NULL AND i.createdAt IS NOT NULL
        GROUP BY r.id
        """)
    List<OldestWork> findOldestWorkOnConnection(long workspaceId, long connectionId);

    interface OldestWork {
        long getRepositoryId();

        Instant getSince();
    }

    /** What the GitLab adapter checks before it monitors a project. */
    @NamedInterface("spi")
    record MonitorCandidate(long id, long nativeId, long providerId, String path) {}

    /** Reload the current project identities under the connection lock before reconciling monitors. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository$MonitorCandidate(
            r.id, r.nativeId, r.providerId, r.nameWithOwner)
        FROM Repository r WHERE r.id IN :ids
        """)
    List<MonitorCandidate> findMonitorCandidates(@Param("ids") List<Long> ids);

    interface MonitoredRepositoryRow {
        long getMonitorId();

        long getConnectionId();

        long getId();

        long getNativeId();

        long getProviderId();

        String getNameWithOwner();

        @Nullable
        String getDefaultBranch();

        /** As {@link Repository#isPublicOnProvider}. */
        boolean getPublicOnProvider();

        /** As {@link Repository#isPrivateOnProvider}. */
        boolean getPrivateOnProvider();

        @Nullable
        Instant getReadersListedAt();

        Repository.@Nullable FeatureAccess getIssuesAccess();

        Repository.@Nullable FeatureAccess getMergeRequestsAccess();

        Repository.@Nullable FeatureAccess getRepositoryAccess();

        @Nullable
        Instant getFeatureAccessReadAt();
    }

    /** The monitored repositories and the facts needed to check who may read and check out each one. */
    @Query("""
        SELECT m.id AS monitorId, m.connectionId AS connectionId, r.id AS id, r.nativeId AS nativeId, r.providerId AS providerId,
            r.nameWithOwner AS nameWithOwner, r.defaultBranch AS defaultBranch,
            CASE WHEN r.visibility = de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository.Visibility.PUBLIC
                AND r.isPrivate = false THEN true ELSE false END AS publicOnProvider,
            CASE WHEN r.visibility = de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository.Visibility.PRIVATE
                THEN true ELSE false END AS privateOnProvider,
            r.readersListedAt AS readersListedAt,
            r.issuesAccess AS issuesAccess, r.mergeRequestsAccess AS mergeRequestsAccess,
            r.repositoryAccess AS repositoryAccess, r.featureAccessReadAt AS featureAccessReadAt
        FROM Repository r JOIN RepositoryToMonitor m ON m.nameWithOwner = r.nameWithOwner
            AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, r.nativeId, r.providerId) = true
        WHERE m.workspaceId = :workspaceId
        """)
    List<MonitoredRepositoryRow> findMonitoredRepositories(@Param("workspaceId") long workspaceId);

    @Query(value = """
        SELECT EXISTS (SELECT FROM repository r JOIN repository_to_monitor rtm ON rtm.name_with_owner=r.name_with_owner
            JOIN repository_proof proof ON proof.monitor_id=rtm.id AND proof.workspace_id=rtm.workspace_id
            WHERE r.id=:repositoryId AND rtm.workspace_id=:workspaceId AND rtm.connection_id=:connectionId
              AND rtm.unavailable_since IS NULL AND proof.is_current AND
        """ + MonitoredRepositoryScope.NATIVE_RTM_R + ")", nativeQuery = true)
    boolean isMonitoredOnConnection(long workspaceId, long connectionId, long repositoryId);

    /** The repository with the tool's own id that the workspace follows through this connection now. */
    @Query(value = """
        SELECT r.id FROM repository r JOIN repository_to_monitor rtm ON rtm.name_with_owner=r.name_with_owner
            JOIN repository_proof proof ON proof.monitor_id=rtm.id AND proof.workspace_id=rtm.workspace_id
            WHERE rtm.native_id=:nativeId AND rtm.workspace_id=:workspaceId AND rtm.connection_id=:connectionId
              AND rtm.unavailable_since IS NULL AND proof.is_current AND
        """ + MonitoredRepositoryScope.NATIVE_RTM_R, nativeQuery = true)
    Optional<Long> findMonitoredOnConnection(long workspaceId, long connectionId, long nativeId);

    @Query("""
        SELECT (COUNT(m) > 0) FROM Repository r JOIN RepositoryToMonitor m ON m.nameWithOwner=r.nameWithOwner
        WHERE r.id=:repositoryId AND m.workspaceId=:workspaceId AND m.connectionId=:connectionId
            AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, r.nativeId, r.providerId) = true
        """)
    boolean monitors(long workspaceId, long connectionId, long repositoryId);

    /** Requires the workspace monitor's exact path, native identity and configured SCM provider. */
    @Query("""
        SELECT (COUNT(r) > 0) FROM Repository r
        WHERE r.id = :repositoryId AND EXISTS (
            SELECT 1 FROM RepositoryToMonitor m
            WHERE m.workspaceId = :workspaceId AND m.nameWithOwner = r.nameWithOwner
                AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, r.nativeId, r.providerId) = true
        )
        """)
    boolean isMonitored(@Param("workspaceId") long workspaceId, @Param("repositoryId") long repositoryId);

    /** Whether any workspace still holds this exact source as an active repository item, monitored or stopped. */
    @WorkspaceAgnostic("Shared source rows outlive one workspace while another workspace still indexes them")
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM item i WHERE i.kind='scm.repository' AND i.parent_id IS NULL
          AND i.source_id=:repositoryId AND i.removed_at IS NULL)
        """, nativeQuery = true)
    boolean isIndexedByAnyWorkspace(@Param("repositoryId") long repositoryId);

    /** Whether this workspace holds the exact source as an active repository item, monitored or stopped. */
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM item i WHERE i.workspace_id=:workspaceId AND i.kind='scm.repository'
          AND i.parent_id IS NULL AND i.source_id=:repositoryId AND i.removed_at IS NULL)
        """, nativeQuery = true)
    boolean isIndexedByWorkspace(@Param("workspaceId") long workspaceId, @Param("repositoryId") long repositoryId);

    /** The sources this workspace holds as active repository items, including stopped GitLab projects. */
    @Query(value = """
        SELECT i.source_id FROM item i WHERE i.workspace_id=:workspaceId AND i.kind='scm.repository'
          AND i.parent_id IS NULL AND i.source_id IS NOT NULL AND i.removed_at IS NULL ORDER BY i.source_id
        """, nativeQuery = true)
    List<Long> findIndexedRepositoryIds(@Param("workspaceId") long workspaceId);

    /**
     * The repositories on {@code providerId} at the workspace's monitored paths. A monitor names a path, and another
     * instance can host the same path, so a caller that writes on the workspace's behalf passes the provider of its
     * active connection.
     */
    @Query("""
        SELECT r FROM Repository r
        WHERE r.providerId = :providerId
        AND EXISTS (
            SELECT 1 FROM RepositoryToMonitor m
            WHERE m.workspaceId = :workspaceId AND m.nameWithOwner = r.nameWithOwner
                AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, r.nativeId, r.providerId) = true
        )
        ORDER BY r.nameWithOwner
        """)
    List<Repository> findAllByWorkspaceMonitorsOnProvider(
            @Param("workspaceId") Long workspaceId, @Param("providerId") Long providerId);
}
