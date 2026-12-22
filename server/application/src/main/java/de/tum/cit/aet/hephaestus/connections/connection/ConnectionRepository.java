package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SyncConnections;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ConnectionRepository extends JpaRepository<Connection, Long> {
    record SourceRow(
            long id,
            IntegrationState state,
            ConnectionConfig config,
            @Nullable String instanceKey,
            @Nullable String outlineOrigin) {}

    /** The active connections of a workspace, or the named one in any state. The type of the config tells the provider. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$SourceRow(
                c.id, c.state, c.config, c.instanceKey, c.outlineOrigin)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId
              AND ((:connectionId IS NOT NULL AND c.id = :connectionId)
                OR (:connectionId IS NULL AND c.state = de.tum.cit.aet.hephaestus.connections.api.IntegrationState.ACTIVE))
            ORDER BY c.createdAt DESC
            """)
    List<SourceRow> findSources(long workspaceId, @Nullable Long connectionId);

    @Query("SELECT c.config FROM Connection c WHERE c.workspaceId = :workspaceId AND c.instanceKey = :instanceKey"
            + " AND c.state = de.tum.cit.aet.hephaestus.connections.api.IntegrationState.UNINSTALLED")
    List<ConnectionConfig> findDisconnectedConfigs(long workspaceId, String instanceKey);

    record SourceConnectionRow(
            long id,
            IntegrationKind kind,
            IntegrationState state,
            long lifecycleGeneration,
            long credentialsGeneration,
            long version,
            ConnectionConfig config,
            @Nullable String instanceKey,
            @Nullable Problem attentionProblem) {}

    /** Of the connections of these kinds: the active ones of a workspace, or the named one in any state. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$SourceConnectionRow(
                c.id, c.kind, c.state, c.lifecycleGeneration, c.credentialsGeneration, c.version, c.config,
                c.instanceKey, c.attentionProblem)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.kind IN :kinds
              AND ((:connectionId IS NOT NULL AND c.id = :connectionId)
                OR (:connectionId IS NULL AND c.state = de.tum.cit.aet.hephaestus.connections.api.IntegrationState.ACTIVE))
            """)
    List<SourceConnectionRow> findSourceConnections(
            long workspaceId, @Nullable Long connectionId, Collection<IntegrationKind> kinds);

    /** What the list and the catalog show. Neither loads a credential, a key or the provider configuration. */
    record SummaryRow(
            long id,
            IntegrationKind kind,
            IntegrationState state,
            @Nullable String displayName,
            Instant createdAt,
            Instant updatedAt,
            boolean appInstallation,
            boolean credentialPresent,
            @Nullable Instant rotationFailedAt,
            @Nullable Problem attentionProblem,
            long lifecycleGeneration) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$SummaryRow(
                c.id, c.kind, c.state, c.displayName, c.createdAt, c.updatedAt,
                CASE WHEN cast(function('jsonb_extract_path_text', c.config, 'type') as String) = 'GITHUB_APP'
                     THEN true ELSE false END,
                CASE WHEN c.credentialsEncrypted IS NULL THEN false ELSE true END,
                c.credentialsRotationFailedAt, c.attentionProblem, c.lifecycleGeneration)
            FROM Connection c WHERE c.workspaceId = :workspaceId
            ORDER BY c.id
            """)
    List<SummaryRow> findSummaryRows(@Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic("Rotates credentials across all workspaces")
    @Query(value = """
                    SELECT id FROM connection
                    WHERE credentials_encrypted IS NOT NULL
                      AND credentials_key_version IS DISTINCT FROM :activeVersion
                      AND credentials_rotation_failed_at IS NULL
                    ORDER BY id
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                    """, nativeQuery = true)
    List<Long> lockCredentialRotationBatch(
            @Param("activeVersion") int activeVersion, @Param("batchSize") int batchSize);

    /**
     * Serializes connection lifecycle changes with sync-job creation. Both paths acquire this row lock
     * before checking their respective state, closing the check-then-act window in which a job could
     * start while an uninstall was committing.
     */
    default Long acquireLifecycleLock(long id, long workspaceId) {
        return findAndLockLifecycleConnection(id, workspaceId).orElseThrow(() -> new EmptyResultDataAccessException(1));
    }

    /**
     * Takes a Slack connection's binding guard for its transition, after the lifecycle lock and before anything the
     * transition erases. The dispatch fence takes the guard before the provider store and the mentor rows, so a
     * transition that erased first could deadlock with it. A connection of another kind has no guard row.
     */
    @Query(value = """
            SELECT connection_id FROM slack_binding_guard WHERE workspace_id = :workspaceId AND connection_id = :id
            FOR NO KEY UPDATE
            """, nativeQuery = true)
    Optional<Long> lockBindingGuard(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Query("SELECT c.version FROM Connection c WHERE c.id = :id AND c.workspaceId = :workspaceId")
    Optional<Long> findLifecycleVersion(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.api.SyncConnections$Source(
                c.workspaceId, c.id, c.kind, c.state, c.instanceKey)
            FROM Connection c WHERE c.workspaceId = :workspaceId AND c.id = :connectionId
            """)
    Optional<SyncConnections.Source> findSyncSource(long workspaceId, long connectionId);

    /** Locks an existing connection; admission can discard one removed while it waited for this lock. */
    @Query(
            value = "SELECT id FROM connection WHERE id = :id AND workspace_id = :workspaceId FOR UPDATE",
            nativeQuery = true)
    Optional<Long> findAndLockLifecycleConnection(@Param("id") long id, @Param("workspaceId") long workspaceId);

    Optional<Connection> findByWorkspaceIdAndKindAndInstanceKey(
            long workspaceId, IntegrationKind kind, @Nullable String instanceKey);

    @WorkspaceAgnostic("Identity ownership is coordinated across workspaces before provider removal")
    List<Connection> findAllByKindAndState(IntegrationKind kind, IntegrationState state);

    @WorkspaceAgnostic(
            "Connect checks shared ownership; webhook admission locks the source GitHub App installation before fan-out")
    List<Connection> findAllByKindAndInstanceKeyAndStateIn(
            IntegrationKind kind, String instanceKey, Collection<IntegrationState> states);

    /** After author admission, never wait for teardown or flush a dirty document before locking its collection. */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @NativeQuery("""
        SELECT id FROM connection
        WHERE workspace_id = :workspaceId AND id = :connectionId AND state = 'ACTIVE'
          AND lifecycle_generation = :lifecycle AND credentials_generation = :credentials
        FOR SHARE SKIP LOCKED
        """)
    Optional<Long> tryHoldGrant(long workspaceId, long connectionId, long lifecycle, long credentials);

    /**
     * The version of the connection if it is active in these generations. PostgreSQL compares the row again after a wait,
     * so the answer never comes from an entity that was loaded before.
     */
    @NativeQuery("""
        SELECT version FROM connection
        WHERE workspace_id = :workspaceId AND id = :connectionId AND kind = :kind AND state = 'ACTIVE'
          AND lifecycle_generation = :lifecycle AND credentials_generation = :credentials
        FOR UPDATE
        """)
    Optional<Long> lockGrant(long workspaceId, long connectionId, String kind, long lifecycle, long credentials);

    @NativeQuery("""
        SELECT id, lifecycle_generation AS "lifecycleGeneration",
               credentials_generation AS "credentialsGeneration", version
        FROM connection
        WHERE workspace_id = :workspaceId AND kind = :kind AND state = 'ACTIVE'
        ORDER BY created_at DESC, id DESC
        LIMIT 1
        FOR UPDATE
        """)
    Optional<ActiveGrantRow> lockActiveGrant(long workspaceId, String kind);

    /** The kind's connections that are not disconnected. A disconnect erased the others' data. */
    @Query("""
        SELECT c FROM Connection c
        WHERE c.workspaceId = :workspaceId
          AND c.kind = :kind
          AND c.state <> de.tum.cit.aet.hephaestus.connections.api.IntegrationState.UNINSTALLED
        """)
    List<Connection> findConnected(@Param("workspaceId") long workspaceId, @Param("kind") IntegrationKind kind);

    /** Unlike {@link #findConnected}, this also answers for a suspended workspace. */
    boolean existsByWorkspaceIdAndKindAndState(long workspaceId, IntegrationKind kind, IntegrationState state);

    /** Lookup for kinds where there is at most one row per (workspace, kind). */
    Optional<Connection> findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(
            long workspaceId, IntegrationKind kind, IntegrationState state);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.connections.api.IntegrationRef(c.kind, c.workspaceId, c.instanceKey, c.id)
        FROM Connection c JOIN Workspace w ON w.id = c.workspaceId
        WHERE c.workspaceId = :workspaceId AND c.kind = :kind
          AND c.state = de.tum.cit.aet.hephaestus.connections.api.IntegrationState.ACTIVE
          AND w.status = de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus.ACTIVE
        """)
    List<IntegrationRef> findActiveRefs(@Param("workspaceId") long workspaceId, @Param("kind") IntegrationKind kind);

    /** The workspace's connections of these kinds in this state; {@code uq_connection_one_active_scm_per_workspace}. */
    List<Connection> findByWorkspaceIdAndStateAndKindIn(
            long workspaceId, IntegrationState state, Collection<IntegrationKind> kinds);

    @NativeQuery("""
            SELECT id FROM connection
             WHERE workspace_id = :workspaceId AND id = :connectionId AND state = 'ACTIVE'
             FOR SHARE
            """)
    Optional<Long> holdActiveForActivity(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    default Optional<Connection> findActive(long workspaceId, IntegrationKind kind) {
        return findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(workspaceId, kind, IntegrationState.ACTIVE);
    }

    /** Permission events invalidate catalog answers even when no monitor changes. JPA updates the managed version too. */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("""
        SELECT c FROM Connection c
        WHERE c.workspaceId=:workspaceId AND c.instanceKey=:instanceKey
          AND c.kind=de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind.GITHUB
          AND c.state=de.tum.cit.aet.hephaestus.connections.api.IntegrationState.ACTIVE
        """)
    Optional<Connection> findActiveInstallationForUpdateAndIncrementVersion(
            @Param("workspaceId") Long workspaceId, @Param("instanceKey") String instanceKey);

    String ACTIVE_INSTALLATION_SNAPSHOT_SQL = """
        SELECT c.id, c.workspace_id, c.lifecycle_generation, c.version
        FROM connection c JOIN workspace w ON w.id=c.workspace_id
        WHERE c.kind='GITHUB' AND c.state='ACTIVE' AND c.instance_key=:instanceKey
          AND c.config->>'type'='GITHUB_APP' AND w.status='ACTIVE'
        """;

    /** The JSON discriminator repeats the partial installation-ownership index predicate. No credentials are read. */
    @WorkspaceAgnostic(
            "Installation reconciliation captures its current workspace and revalidates that exact connection before writes")
    @NativeQuery(ACTIVE_INSTALLATION_SNAPSHOT_SQL)
    Optional<InstallationConnections.InstallationSnapshot> findActiveInstallationSnapshot(
            @Param("instanceKey") String instanceKey);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$WorkspaceConfigRow(
               c.workspaceId, c.kind, c.config)
        FROM Connection c
        WHERE c.workspaceId IN :workspaceIds
          AND c.state = de.tum.cit.aet.hephaestus.connections.api.IntegrationState.ACTIVE
        """)
    List<WorkspaceConfigRow> findActiveWorkspaceConfigs(@Param("workspaceIds") Collection<Long> workspaceIds);

    record WorkspaceConfigRow(Long workspaceId, IntegrationKind kind, ConnectionConfig config) {}

    /** Connections in {@code state} whose provider teardown is still pending, across workspaces. */
    @WorkspaceAgnostic("Uncaptured removals prohibit adoption until their durable identity is captured")
    List<Connection> findByStateAndProviderTeardownRequestedAtNotNull(IntegrationState state);

    /** Oldest request first, so the most overdue credential is erased first. */
    @WorkspaceAgnostic("The expiry of retained credentials runs across workspaces")
    List<Connection> findByStateAndProviderTeardownRequestedAtBeforeOrderByProviderTeardownRequestedAtAsc(
            IntegrationState state, Instant cutoff);

    /**
     * The Connection by primary key, scoped to its workspace (the predicate the tenancy inspector
     * requires) and deliberately state-agnostic: deactivation cleanup runs after the row left ACTIVE.
     */
    Optional<Connection> findByIdAndWorkspaceId(Long id, long workspaceId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries$ConnectionView(
                c.id, c.kind, c.state, c.config, c.instanceKey, c.displayName)
            FROM Connection c WHERE c.workspaceId = :workspaceId
            """)
    List<ConnectionQueries.ConnectionView> findViewsByWorkspaceId(@Param("workspaceId") long workspaceId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries$ConnectionSnapshot(
                c.id, c.version, c.config)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.kind = :kind AND c.state = :state
            ORDER BY c.createdAt DESC
            """)
    List<ConnectionQueries.ConnectionSnapshot> findViewsInState(
            long workspaceId, IntegrationKind kind, IntegrationState state, Limit limit);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries$ConnectionView(
                c.id, c.kind, c.state, c.config, c.instanceKey, c.displayName)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.kind = :kind AND c.id = :connectionId
            """)
    Optional<ConnectionQueries.ConnectionView> findView(long workspaceId, IntegrationKind kind, long connectionId);

    /** At most one row: {@code uq_connection}. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries$ConnectionView(
                c.id, c.kind, c.state, c.config, c.instanceKey, c.displayName)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.kind = :kind AND c.instanceKey = :instanceKey
            """)
    Optional<ConnectionQueries.ConnectionView> findViewByInstanceKey(
            long workspaceId, IntegrationKind kind, String instanceKey);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries$ConnectionView(
                c.id, c.kind, c.state, c.config, c.instanceKey, c.displayName)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.kind = :kind
              AND c.state = de.tum.cit.aet.hephaestus.connections.api.IntegrationState.ACTIVE
            ORDER BY c.createdAt DESC
            """)
    List<ConnectionQueries.ConnectionView> findActiveViews(long workspaceId, IntegrationKind kind, Limit limit);

    @Query("SELECT c FROM Connection c WHERE c.workspaceId = :workspaceId")
    List<Connection> findByWorkspaceId(@Param("workspaceId") long workspaceId);

    /**
     * Ids of every workspace holding a Connection of the given kind in the given state — the cross-workspace
     * fan-out a periodic sync scheduler enumerates. The emitted SQL selects {@code workspace_id}, so it
     * satisfies the tenancy inspector without a bypass.
     */
    @Query("SELECT DISTINCT c.workspaceId FROM Connection c WHERE c.kind = :kind AND c.state = :state")
    List<Long> findWorkspaceIdsByKindAndState(
            @Param("kind") IntegrationKind kind, @Param("state") IntegrationState state);

    /**
     * Ids of the workspaces holding a {@code kind} connection in {@code state} for one provider instance — how a
     * provider-side id such as a Slack team resolves to its tenant. Cross-workspace by design; selecting
     * {@code workspace_id} satisfies the tenancy inspector without a bypass.
     */
    @Query("""
            SELECT c.workspaceId FROM Connection c
             WHERE c.kind = :kind AND c.instanceKey = :instanceKey AND c.state = :state
            """)
    List<Long> findWorkspaceIdsByKindAndInstanceKeyAndState(
            @Param("kind") IntegrationKind kind,
            @Param("instanceKey") String instanceKey,
            @Param("state") IntegrationState state,
            Limit limit);

    /**
     * Resolves the ACTIVE Outline Connection that registered {@code subscriptionId} — a single
     * indexed probe on {@code ix_connection_outline_subscription} (a partial expression index on
     * {@code (config ->> 'webhookSubscriptionId') WHERE kind='OUTLINE' AND state='ACTIVE'}).
     *
     * <p>It runs once per consumed delivery, and the subscription id comes from the delivery body. It
     * must therefore cost O(1) regardless of how many workspaces have Outline connected.
     *
     * <p>Native, not JPQL: JPQL cannot express the Postgres {@code ->>} JSONB operator, and the
     * predicate must be literally {@code kind = 'OUTLINE' AND state = 'ACTIVE'} for the planner to
     * pick the partial index. {@code workspace_id} is in the projection, which is what the tenancy
     * statement inspector requires; the query is deliberately cross-workspace because the
     * subscription id IS the tenant selector — see {@code OutlineAccess#forDelivery},
     * which fails closed on a non-unique match.
     *
     * <p>Returns a list (not {@code Optional}) so a corrupt fleet-wide duplicate surfaces as an
     * ambiguity the caller can reject, rather than as a {@code NonUniqueResultException} thrown at
     * an anonymous caller.
     */
    @Query(value = """
        SELECT c.workspace_id AS "workspaceId", c.id AS "connectionId",
               c.config ->> 'serverUrl' AS "serverUrl",
               c.config ->> 'webhookRoute' AS "route"
        FROM connection c
        WHERE c.kind = 'OUTLINE'
          AND c.state = 'ACTIVE'
          AND c.config ->> 'webhookSubscriptionId' = :subscriptionId
        """, nativeQuery = true)
    List<OutlineSubscriptionProjection> findOutlineSubscriptionsBySubscriptionId(
            @Param("subscriptionId") String subscriptionId);

    /**
     * Every ACTIVE Outline connection and the route its change-notification subscription posts to ({@code null} when
     * none is registered). Deliberately unscoped: the server projects the routes of every workspace to the receiver,
     * which holds no database, and heals the connections that have none.
     */
    @Query(value = """
        SELECT c.workspace_id AS "workspaceId",
               c.config ->> 'webhookRoute' AS "route"
        FROM connection c
        WHERE c.kind = 'OUTLINE'
          AND c.state = 'ACTIVE'
        """, nativeQuery = true)
    List<OutlineRouteRow> findActiveOutlineRoutes();

    interface ActiveGrantRow {
        long getId();

        long getLifecycleGeneration();

        long getCredentialsGeneration();

        long getVersion();
    }

    /** One ACTIVE Outline connection's workspace and webhook route. */
    interface OutlineRouteRow {
        Long getWorkspaceId();

        @Nullable
        String getRoute();
    }

    /**
     * The (workspace, server, route) behind one Outline change-notification
     * subscription. Aliases in the native query above are quoted so the JDBC column labels match
     * these getters exactly (Postgres folds unquoted identifiers to lower-case).
     */
    interface OutlineSubscriptionProjection {
        long getConnectionId();

        long getWorkspaceId();

        @Nullable
        String getServerUrl();

        @Nullable
        String getRoute();
    }

    /**
     * Records that exactly this ciphertext could not be read, and only once: a credential replaced
     * since the failed read has a different ciphertext and is left alone. The record advances the
     * version, so an entity loaded before it and flushed after it fails its optimistic check instead
     * of silently writing the stale value back. It never waits on the target row: a row another
     * transaction holds locked — as disconnect does while it revokes the credential it just read — is
     * skipped, and the record is left for a later read.
     */
    @Modifying
    @Query(value = """
                    UPDATE connection
                    SET credentials_rotation_failed_at = :at, version = version + 1
                    WHERE workspace_id = :workspaceId
                      AND id = (
                          SELECT id FROM connection
                          WHERE id = :id
                            AND workspace_id = :workspaceId
                            AND credentials_encrypted = :ciphertext
                            AND credentials_rotation_failed_at IS NULL
                          FOR UPDATE SKIP LOCKED)
                    """, nativeQuery = true)
    int markCredentialsUnreadable(
            @Param("id") Long id,
            @Param("workspaceId") Long workspaceId,
            @Param("ciphertext") byte[] ciphertext,
            @Param("at") Instant at);

    /** Clears the record once the same ciphertext reads again, as after the right key is restored. */
    @Modifying
    @Query(value = """
                    UPDATE connection
                    SET credentials_rotation_failed_at = NULL, version = version + 1
                    WHERE workspace_id = :workspaceId
                      AND id = (
                          SELECT id FROM connection
                          WHERE id = :id
                            AND workspace_id = :workspaceId
                            AND credentials_encrypted = :ciphertext
                            AND credentials_rotation_failed_at IS NOT NULL
                          FOR UPDATE SKIP LOCKED)
                    """, nativeQuery = true)
    int markCredentialsReadable(
            @Param("id") Long id, @Param("workspaceId") Long workspaceId, @Param("ciphertext") byte[] ciphertext);

    boolean existsByWorkspaceIdInAndCredentialsEncryptedIsNotNull(List<Long> workspaceIds);

    @Query(
            value = "SELECT display_name FROM connection WHERE workspace_id = :workspaceId"
                    + " AND id = ANY(CAST(:ids AS bigint[])) AND display_name IS NOT NULL",
            nativeQuery = true)
    List<String> findDisplayNamesForErasure(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    @Modifying(flushAutomatically = true)
    @Query(
            value = "UPDATE connection SET display_name = :label, config = config - 'orgLogin', version = version + 1"
                    + " WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS bigint[]))"
                    + " AND (display_name IS DISTINCT FROM :label OR config->'orgLogin' IS NOT NULL)",
            nativeQuery = true)
    int eraseLogin(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids, @Param("label") String label);

    @Query(
            value = "SELECT count(*) FROM connection WHERE workspace_id = :workspaceId"
                    + " AND id = ANY(CAST(:ids AS bigint[])) AND kind IN ('GITHUB', 'GITLAB')",
            nativeQuery = true)
    long countScmConnections(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    /** Whether any connection of the workspace, also an uninstalled one, belongs to a GitLab group. */
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM connection WHERE workspace_id = :workspaceId AND kind = 'GITLAB'"
                    + " AND config->>'gitlabGroupId' IS NOT NULL)",
            nativeQuery = true)
    boolean hasGitLabGroupConnection(@Param("workspaceId") long workspaceId);
}
