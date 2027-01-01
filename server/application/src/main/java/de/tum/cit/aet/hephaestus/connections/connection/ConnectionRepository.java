package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppConnections;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AppRegistrations.AppConnectionDTO;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.EndedConnection;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig.CredentialUse;
import de.tum.cit.aet.hephaestus.connections.rules.Upkeep.Waiting;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public interface ConnectionRepository extends JpaRepository<Connection, Long>, AppConnections {
    @Override
    @WorkspaceAgnostic("An organization administrator sees the connections that use an app in that organization")
    @NativeQuery("""
            SELECT c.workspace_id,c.id AS connection_id FROM connection c
            JOIN workspace w ON w.id=c.workspace_id
            WHERE c.app_id=:app AND w.organization_id=current_organization() AND c.state='ACTIVE'
              AND (CAST(:workspace AS bigint) IS NULL OR c.workspace_id=:workspace)
            ORDER BY c.workspace_id,c.id
            """)
    List<AppConnectionDTO> activeForApp(UUID app, @Nullable Long workspace);

    @Override
    @WorkspaceAgnostic("The first host can count active connections for an instance app without listing them")
    @NativeQuery("SELECT public.app_connection_count(:app)")
    long instanceAppCount(UUID app);

    static <T> Optional<T> unique(List<T> matches) {
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    record SourcePath(long connectionId, String path) {}

    @WorkspaceAgnostic("Operator gauges match waiting repository proofs to the configured account of each connection")
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$SourcePath(
                c.id, c.root.path)
            FROM Connection c WHERE c.state = ACTIVE AND c.kind IN :kinds AND c.root.path IS NOT NULL
            """)
    List<SourcePath> findActiveSourcePaths(Collection<IntegrationKind> kinds);

    record MonitorSource(String kind, @Nullable Long serverId) {}

    @NativeQuery("""
            SELECT kind, server_id FROM connection
            WHERE workspace_id = :workspaceId AND id = :connectionId AND state = 'ACTIVE' FOR SHARE
            """)
    Optional<MonitorSource> lockMonitorSource(long workspaceId, long connectionId);

    String REPOSITORY_ACCESS = """
        SELECT id, credentials_generation, lifecycle_generation, repository_access_generation,
               repository_access_changed_at, problems -> 'CREDENTIAL_REFUSED' IS NOT NULL AS refused,
               public.repository_sync_problem(kind, problems) IS NOT NULL AS blocked, statement_timestamp() AS observed_at
        FROM connection
        WHERE workspace_id = :workspaceId AND kind = :kind AND server_id = :serverId AND state = 'ACTIVE'
        """;

    @NativeQuery(REPOSITORY_ACCESS + " AND id = :connectionId")
    Optional<RepositorySources.Access> repositoryAccess(
            long workspaceId, String kind, long serverId, long connectionId);

    @NativeQuery(REPOSITORY_ACCESS)
    List<RepositorySources.Access> repositoryAccess(long workspaceId, String kind, long serverId);

    @NativeQuery(REPOSITORY_ACCESS + """
        AND id = :connectionId AND credentials_generation = :credentialGeneration
        AND lifecycle_generation = :lifecycleGeneration FOR SHARE
        """)
    Optional<RepositorySources.Access> lockRepositoryAnswer(
            long workspaceId,
            String kind,
            long serverId,
            long connectionId,
            long credentialGeneration,
            long lifecycleGeneration);

    @NativeQuery("SELECT id FROM connection WHERE workspace_id = :workspaceId ORDER BY id FOR SHARE")
    List<Long> shareForNotices(long workspaceId);

    record SourceConnectionRow(
            long id,
            IntegrationKind kind,
            ConnectionState state,
            long lifecycleGeneration,
            long credentialsGeneration,
            long version,
            ConnectionConfig config,
            @Nullable String providerAccountId,
            Connection.@Nullable Root root,
            @Nullable Instant activatedAt,
            @Nullable Instant rotationFailedAt,
            Map<ConnectionProblemType, ReportedProblem> reported,
            @Nullable Long serverId) {}

    /**
     * The active connections of a workspace, or the named one in any state, of every kind. The caller chooses the kinds,
     * because Hibernate keeps no plan of a query with a list parameter.
     */
    @Transactional(readOnly = true)
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$SourceConnectionRow(
                c.id, c.kind, c.state, c.lifecycleGeneration, c.credentialsGeneration, c.version, c.config,
                c.providerAccountId, c.root, c.activatedAt, c.credentialsReencryptionFailedAt, c.problems, c.serverId)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId
              AND ((:connectionId IS NOT NULL AND c.id = :connectionId)
                OR (:connectionId IS NULL AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE))
            """)
    List<SourceConnectionRow> findActiveOrNamed(long workspaceId, @Nullable Long connectionId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$SourceConnectionRow(
                c.id, c.kind, c.state, c.lifecycleGeneration, c.credentialsGeneration, c.version, c.config,
                c.providerAccountId, c.root, c.activatedAt, c.credentialsReencryptionFailedAt, c.problems, c.serverId)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.kind IN :kinds
            ORDER BY c.activatedAt DESC NULLS LAST, c.id DESC
            """)
    List<SourceConnectionRow> findSourceConnectionsInAnyState(long workspaceId, Collection<IntegrationKind> kinds);

    /**
     * What the list, the catalog and a sync status show. No reader needs a credential or a key.
     */
    record SummaryRow(
            long id,
            IntegrationKind kind,
            ConnectionState state,
            @Nullable String displayName,
            Instant createdAt,
            Instant updatedAt,
            ConnectionConfig config,
            boolean credentialPresent,
            @Nullable Instant rotationFailedAt,
            Map<ConnectionProblemType, ReportedProblem> reported,
            @Nullable Instant eraseAfter,
            long lifecycleGeneration,
            Connection.@Nullable Root root) {
        /** Whether the provider manages the access, as for an installation of its app, and no credential is stored. */
        public boolean managedAtProvider() {
            return config.credentialUse() == CredentialUse.IDENTITY;
        }

        public @Nullable ConnectionProblem problem() {
            return ConnectionProblems.first(facts());
        }

        /** All problems, for a rule that asks for one type. {@link #problem} is only the one that a page shows. */
        public List<ConnectionProblem> problems() {
            return ConnectionProblems.of(facts());
        }

        private ConnectionProblems.Facts facts() {
            return new ConnectionProblems.Facts(state, config.credentialUse(), rotationFailedAt, reported);
        }
    }

    String SELECT_SUMMARY = """
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$SummaryRow(
                c.id, c.kind, c.state, c.displayName, c.createdAt, c.updatedAt,
                c.config,
                CASE WHEN c.credentialsEncrypted IS NULL THEN false ELSE true END,
                c.credentialsReencryptionFailedAt, c.problems,
                CASE WHEN c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED
                     THEN c.eraseAfter END,
                c.lifecycleGeneration, c.root)
            FROM Connection c
            """;

    /** Fails if this server cannot read the settings of one of the connections, so it names the tools. */
    @Query(SELECT_SUMMARY + "WHERE c.workspaceId = :workspaceId AND c.kind IN :kinds ORDER BY c.id")
    List<SummaryRow> findSummaryRows(long workspaceId, Collection<IntegrationKind> kinds);

    @Query(SELECT_SUMMARY + "WHERE c.workspaceId = :workspaceId AND c.kind = :kind ORDER BY c.id")
    List<SummaryRow> findSummaryRows(long workspaceId, IntegrationKind kind);

    @Query(SELECT_SUMMARY + "WHERE c.workspaceId = :workspaceId AND c.id = :connectionId")
    Optional<SummaryRow> findSummaryRow(long workspaceId, long connectionId);

    /** Since when the provider refuses the credential. An earlier release did not record the time. */
    default Optional<Instant> findCredentialRefusedSince(long workspaceId, IntegrationKind kind) {
        return findSummaryRows(workspaceId, kind).stream()
                .flatMap(row -> row.problems().stream()
                        .filter(problem -> problem.type() == ConnectionProblemType.CREDENTIAL_REFUSED)
                        .map(problem -> Objects.requireNonNullElse(problem.since(), row.updatedAt())))
                .findFirst();
    }

    /** A credential that the key replacement holds. It needs nothing that this server may not know. */
    interface CredentialToRotate extends Connection.StoredCredential {
        long getId();

        /** Text, because {@link IntegrationKind} may not have the tool of the row. */
        String getKind();
    }

    @WorkspaceAgnostic("Rotates credentials across all workspaces")
    @NativeQuery(Connection.SELECT_STORED_CREDENTIALS + """
        WHERE credentials_encrypted IS NOT NULL
          AND credentials_key_version IS DISTINCT FROM :activeVersion
          AND credentials_reencryption_failed_at IS NULL
        ORDER BY id
        LIMIT :batchSize
        FOR UPDATE SKIP LOCKED
        """)
    List<CredentialToRotate> lockCredentialRotationBatch(
            @Param("activeVersion") int activeVersion, @Param("batchSize") int batchSize);

    /** Stores the same credential under another key, so its generation stays. The caller holds the row. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
                    UPDATE connection
                    SET credentials_encrypted = :ciphertext, credentials_alg = :algorithm,
                        credentials_key_version = :keyVersion, credentials_reencryption_failed_at = NULL,
                        version = version + 1
                    WHERE id = :id AND workspace_id = :workspaceId
                    """, nativeQuery = true)
    int storeReencrypted(long id, long workspaceId, byte[] ciphertext, String algorithm, int keyVersion);

    /** A purge can release leftover credentials only after the erasure of the local data. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
                    UPDATE connection
                    SET provider_resource_cleanup_requested_at = CASE
                            WHEN provider_resource_cleanup_recorded_for_generation = lifecycle_generation THEN NULL
                            ELSE provider_resource_cleanup_requested_at END,
                        token_digest = NULL, credentials_encrypted = NULL, credentials_alg = NULL,
                        credentials_key_version = NULL, credentials_reencryption_failed_at = NULL,
                        credentials_renewal_sent_at = NULL,
                        webhook_check_tries = NULL, webhook_check_next_at = NULL,
                        webhook_check_generation = NULL, webhook_check_projects = NULL,
                        credentials_generation = credentials_generation + 1, updated_at = now(), version = version + 1
                    WHERE workspace_id = :workspaceId AND kind NOT IN (:kinds)
                      AND state = 'DISCONNECTED' AND erase_after IS NULL
                      AND (credentials_encrypted IS NOT NULL OR provider_resource_cleanup_requested_at IS NOT NULL)
                    """, nativeQuery = true)
    int releaseOtherTools(long workspaceId, Collection<String> kinds);

    /** The version stays, so a writer that read the connection before does not fail because of a wait. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        UPDATE connection
        SET webhook_check_tries = :#{#wait.tries()}, webhook_check_next_at = :#{#wait.next()},
            webhook_check_generation = :#{#wait.about().generation()},
            webhook_check_projects = CAST(:projects AS bigint[])
        WHERE id = :id AND workspace_id = :workspaceId
          AND state = 'ACTIVE' AND lifecycle_generation = :lifecycleGeneration
        """)
    void storeWebhookWait(long id, long workspaceId, long lifecycleGeneration, Waiting wait, Long[] projects);

    /** It does not flush: the caller can be about to change more of the connection, and that change is one write. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @NativeQuery("""
        UPDATE connection
        SET webhook_check_tries = NULL, webhook_check_next_at = NULL,
            webhook_check_generation = NULL, webhook_check_projects = NULL
        WHERE id = :id AND workspace_id = :workspaceId AND webhook_check_tries IS NOT NULL
        """)
    void endWebhookWait(long id, long workspaceId);

    /**
     * Serializes connection lifecycle changes with sync-job creation. Both paths acquire this row lock
     * before checking their respective state, closing the check-then-act window in which a job could
     * start while an uninstall was committing.
     */
    default Long acquireLifecycleLock(long id, long workspaceId) {
        return findAndLockLifecycleConnection(id, workspaceId).orElseThrow(() -> new EmptyResultDataAccessException(1));
    }

    /** When the connection was made. A reconnect keeps this time. */
    @Query("SELECT c.createdAt FROM Connection c WHERE c.id = :id AND c.workspaceId = :workspaceId")
    Optional<Instant> findCreatedAt(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Query("SELECT c.version FROM Connection c WHERE c.id = :id AND c.workspaceId = :workspaceId")
    Optional<Long> findLifecycleVersion(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.SyncConnections$Source(
                c.workspaceId, c.id, c.kind, c.state, c.providerAccountId, c.lifecycleGeneration, c.origin)
            FROM Connection c WHERE c.workspaceId = :workspaceId AND c.id = :connectionId
            """)
    Optional<SyncConnections.Source> findSyncSource(long workspaceId, long connectionId);

    @WorkspaceAgnostic("The sync timer asks for the connections of every workspace, and scopes what it does with each")
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.SyncConnections$Active(
                c.workspaceId, c.id, c.kind, COALESCE(c.activatedAt, c.createdAt))
            FROM Connection c WHERE c.state = ACTIVE AND c.kind IN :kinds ORDER BY c.id
            """)
    List<SyncConnections.Active> findActiveSyncSources(Collection<IntegrationKind> kinds);

    /** Locks an existing connection; admission can discard one removed while it waited for this lock. */
    @Query(
            value = "SELECT id FROM connection WHERE id = :id AND workspace_id = :workspaceId FOR UPDATE",
            nativeQuery = true)
    Optional<Long> findAndLockLifecycleConnection(@Param("id") long id, @Param("workspaceId") long workspaceId);

    /** Only for accounts unique within a tool. An ambiguous native ID cannot select a server. */
    @Query("""
        SELECT c FROM Connection c
        WHERE c.workspaceId = :workspaceId AND c.kind = :kind AND c.providerAccountId = :providerAccountId
        """)
    Optional<Connection> findByProviderAccount(long workspaceId, IntegrationKind kind, String providerAccountId);

    @WorkspaceAgnostic("Identity ownership is coordinated across workspaces before removal at a provider")
    List<Connection> findAllByKindAndState(IntegrationKind kind, ConnectionState state);

    /**
     * The stored tokens of the active connections of a kind that name their server. It reads neither the settings nor
     * the problems, so a row whose JSON cannot be read hides no token of the others. Cross-workspace by design;
     * selecting {@code workspace_id} satisfies the tenancy inspector without a bypass.
     */
    @NativeQuery(Connection.SELECT_STORED_TOKENS
            + " WHERE kind = :kind AND state = 'ACTIVE' AND origin IS NOT NULL AND credentials_encrypted IS NOT NULL")
    List<Connection.StoredToken> findStoredTokens(String kind);

    /**
     * As {@link #findStoredTokens}, with each connection that still needs its token: an ended connection needs it while the
     * removal of one of its webhooks is open. An ended one of {@code owners} does not count, because its token is the one
     * that may end. Also a row without an origin counts.
     */
    @NativeQuery(Connection.SELECT_STORED_TOKENS + """
             WHERE kind = :kind AND credentials_encrypted IS NOT NULL
               AND (state = 'ACTIVE' OR id NOT IN (:owners) AND EXISTS (
                   SELECT 1 FROM provider_resource_operation_owner removal
                   JOIN provider_resource_operation resource ON resource.id = removal.operation_id
                   WHERE removal.workspace_id = connection.workspace_id AND removal.connection_id = connection.id
                     AND resource.resource_type <> 'BOT_TOKEN'))
            """)
    List<Connection.StoredToken> findNeededTokens(String kind, Collection<Long> owners);

    @WorkspaceAgnostic("Connect checks shared ownership; webhook admission locks the shared source before fan-out")
    List<Connection> findAllByKindAndProviderAccountIdAndStateIn(
            IntegrationKind kind, String providerAccountId, Collection<ConnectionState> states);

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

    /** As {@link #lockGrant}, with a lock that writers of the connection's data take together. */
    @NativeQuery("""
        SELECT version FROM connection
        WHERE workspace_id = :workspaceId AND id = :connectionId AND kind = :kind AND state = 'ACTIVE'
          AND lifecycle_generation = :lifecycle AND credentials_generation = :credentials
        FOR SHARE
        """)
    Optional<Long> shareGrant(long workspaceId, long connectionId, String kind, long lifecycle, long credentials);

    /**
     * As {@link #shareGrant}, but it never waits. It does not flush: the caller has changed rows that it must lock only
     * after this one.
     */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @NativeQuery("""
        SELECT id FROM connection
        WHERE workspace_id = :workspaceId AND id = :connectionId AND kind = :kind AND state = 'ACTIVE'
          AND lifecycle_generation = :lifecycle AND credentials_generation = :credentials
        FOR SHARE SKIP LOCKED
        """)
    Optional<Long> tryShareGrant(long workspaceId, long connectionId, String kind, long lifecycle, long credentials);

    /** The connection whose data is stored: the active one, or a removed one that keeps its data until the erasure. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
        SELECT c.id FROM Connection c
        WHERE c.workspaceId = :workspaceId AND c.kind = :kind AND c.providerAccountId = :providerAccountId
          AND (c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
            OR (c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED AND c.eraseAfter IS NOT NULL))
        """)
    Optional<Long> shareStored(long workspaceId, IntegrationKind kind, String providerAccountId);

    @NativeQuery("""
        SELECT id, lifecycle_generation AS "lifecycleGeneration",
               credentials_generation AS "credentialsGeneration", version
        FROM connection
        WHERE workspace_id = :workspaceId AND kind = :kind AND state = 'ACTIVE'
          AND (CAST(:connectionId AS bigint) IS NULL OR id = :connectionId)
        ORDER BY id
        LIMIT 2
        FOR UPDATE
        """)
    List<ActiveGrantRow> lockActiveGrants(long workspaceId, String kind, @Nullable Long connectionId);

    boolean existsByWorkspaceIdAndKindAndState(long workspaceId, IntegrationKind kind, ConnectionState state);

    /** The workspace's connections of these kinds in this state. */
    List<Connection> findByWorkspaceIdAndStateAndKindIn(
            long workspaceId, ConnectionState state, Collection<IntegrationKind> kinds);

    record ActiveConnectionRow(
            long workspaceId,
            IntegrationKind kind,
            ConnectionState state,
            ConnectionConfig config,
            @Nullable Instant rotationFailedAt,
            Map<ConnectionProblemType, ReportedProblem> reported) {
        List<ConnectionProblem> problems() {
            return ConnectionProblems.of(
                    new ConnectionProblems.Facts(state, config.credentialUse(), rotationFailedAt, reported));
        }
    }

    @WorkspaceAgnostic(
            "An operator counts the problems of all workspaces; only the count per tool and problem is shown")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$ActiveConnectionRow(
               c.workspaceId, c.kind, c.state, c.config, c.credentialsReencryptionFailedAt, c.problems)
        FROM Connection c
        WHERE c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE AND c.kind IN :kinds
        """)
    List<ActiveConnectionRow> findActiveRows(Collection<IntegrationKind> kinds);

    @NativeQuery("""
            SELECT id FROM connection
             WHERE workspace_id = :workspaceId AND id = :connectionId AND state = 'ACTIVE'
             FOR SHARE
            """)
    Optional<Long> shareActive(long workspaceId, long connectionId);

    @NativeQuery("""
        SELECT jsonb_exists(allowed_actions,:operation) FROM connection
        WHERE workspace_id=:workspaceId AND id=:connectionId AND state='ACTIVE' AND kind=:kind
        FOR SHARE
        """)
    Optional<Boolean> shareAction(long workspaceId, long connectionId, String kind, String operation);

    /** Includes ended connections. The caller holds the workspace row. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        UPDATE public.connection SET authorization_generation = authorization_generation + 1
        WHERE workspace_id = :workspaceId AND kind = :kind
        """)
    void endAuthorization(long workspaceId, String kind);

    /** The account of a connection at its provider, and its authorization generation. */
    interface AuthorizationRow {
        String getTeamId();

        long getGeneration();
    }

    /**
     * Share-locks an active connection that has an account at the provider. The caller names the connection by its ID,
     * so the query asks for no kind. A row that a writer holds is skipped with no error, so the caller's transaction
     * stays usable.
     */
    @NativeQuery("""
            SELECT provider_team_id AS "teamId", authorization_generation AS "generation" FROM connection
            WHERE workspace_id = :workspaceId AND id = :connectionId
              AND state = 'ACTIVE' AND provider_team_id IS NOT NULL
            FOR SHARE SKIP LOCKED
            """)
    Optional<AuthorizationRow> tryShareAuthorization(long workspaceId, long connectionId);

    /** Without a lock: it tells a skipped row of {@link #tryShareAuthorization} from a missing one. */
    @NativeQuery("""
            SELECT EXISTS (SELECT 1 FROM connection
            WHERE workspace_id = :workspaceId AND id = :connectionId
              AND state = 'ACTIVE' AND provider_team_id IS NOT NULL)
            """)
    boolean hasActiveAuthorization(long workspaceId, long connectionId);

    /** What an adapter may read, from the row as the database holds it now. Never loads a credential. */
    String SELECT_STORED = """
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery$StoredConnection(
                c.workspaceId, c.id, c.kind, c.lifecycleGeneration, c.credentialsGeneration, c.state, c.config,
                CASE WHEN c.credentialsEncrypted IS NULL THEN false ELSE true END, c.activatedAt,c.serverId)
            FROM Connection c
            """;

    @Query(SELECT_STORED + "WHERE c.workspaceId = :workspaceId AND c.kind = :kind ORDER BY c.createdAt DESC, c.id DESC")
    List<StoredConnection> findStored(long workspaceId, IntegrationKind kind);

    /** Reads no other row, so an ended connection with settings that nobody can read does not stop the active one. */
    @Query(SELECT_STORED + "WHERE c.workspaceId = :workspaceId AND c.kind = :kind AND c.state = :state"
            + " ORDER BY c.createdAt DESC, c.id DESC")
    List<StoredConnection> findStored(long workspaceId, IntegrationKind kind, ConnectionState state);

    @Query(SELECT_STORED + "WHERE c.workspaceId = :workspaceId AND c.kind = :kind AND c.id = :connectionId")
    Optional<StoredConnection> findStored(long workspaceId, IntegrationKind kind, long connectionId);

    @Query(SELECT_STORED + "WHERE c.kind = :kind AND c.serverId IN :serverIds ORDER BY c.id")
    List<StoredConnection> findStoredAt(IntegrationKind kind, Collection<Long> serverIds);

    default Optional<Connection> findActive(long workspaceId, IntegrationKind kind) {
        return unique(findByWorkspaceIdAndStateAndKindIn(workspaceId, ConnectionState.ACTIVE, List.of(kind)));
    }

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$WorkspaceConfigRow(
               c.id, c.workspaceId, c.kind, c.root.path, c.config)
        FROM Connection c
        WHERE c.workspaceId IN :workspaceIds AND c.kind IN :kinds
          AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
        """)
    List<WorkspaceConfigRow> findActiveWorkspaceConfigs(
            Collection<Long> workspaceIds, Collection<IntegrationKind> kinds);

    record WorkspaceConfigRow(
            Long connectionId,
            Long workspaceId,
            IntegrationKind kind,
            @Nullable String accountPath,
            ConnectionConfig config) {}

    /** Connections in {@code state} whose removal at the provider is still pending, across workspaces. */
    @WorkspaceAgnostic("Uncaptured removals prohibit adoption until their durable identity is captured")
    List<Connection> findByKindAndStateAndProviderResourceCleanupRequestedAtNotNull(
            IntegrationKind kind, ConnectionState state);

    /** The key alone, so that one connection with settings that nobody can read does not stop the others. */
    record ConnectionKey(long id, long workspaceId) {}

    /** Oldest request first, so the most overdue credential is erased first. */
    @WorkspaceAgnostic("The expiry of retained credentials runs across workspaces")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$ConnectionKey(
               c.id, c.workspaceId)
        FROM Connection c
        WHERE c.state = :state AND c.providerResourceCleanupRequestedAt < :cutoff
        ORDER BY c.providerResourceCleanupRequestedAt
        """)
    List<ConnectionKey> findCleanupsRequestedBefore(ConnectionState state, Instant cutoff);

    /**
     * The Connection by primary key, scoped to its workspace (the predicate the tenancy inspector
     * requires) and deliberately state-agnostic: deactivation cleanup runs after the row left ACTIVE.
     */
    Optional<Connection> findByIdAndWorkspaceId(Long id, long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Connection c WHERE c.workspaceId=:workspaceId AND c.id=:id")
    Optional<Connection> lockForSettings(long workspaceId, long id);

    /** Whether another active connection of the workspace has the same account on the same server. */
    @Query("""
            SELECT count(other) > 0 FROM Connection c
            JOIN Connection other ON other.workspaceId = c.workspaceId AND other.kind = c.kind
                AND other.origin = c.origin AND other.providerAccountId = c.providerAccountId
            WHERE c.id = :id AND c.workspaceId = :workspaceId AND other.id <> c.id
              AND other.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
            """)
    boolean hasActiveTwin(long workspaceId, long id);

    /** A connection with its stored settings. They stay inside Connections. */
    record SettingsRow(
            long id,
            IntegrationKind kind,
            ConnectionState state,
            ConnectionConfig config,
            @Nullable String providerAccountId,
            @Nullable String displayName) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$SettingsRow(
                c.id, c.kind, c.state, c.config, c.providerAccountId, c.displayName)
            FROM Connection c WHERE c.workspaceId = :workspaceId AND c.kind IN :kinds
            """)
    List<SettingsRow> findSettingsRows(long workspaceId, Collection<IntegrationKind> kinds);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery$ConnectionView(
                c.id, c.kind, c.state, c.providerAccountId, c.displayName)
            FROM Connection c WHERE c.workspaceId = :workspaceId
            """)
    List<ConnectionView> findViewsByWorkspaceId(@Param("workspaceId") long workspaceId);

    /** The active connection, or an ended one whose data waits for its erasure. */
    String HOLDS_DATA = """
            (c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
              OR (c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED
                AND c.eraseAfter IS NOT NULL))
            """;

    /** Do not deserialize settings that an older server cannot read. */
    @Query("SELECT DISTINCT c.kind FROM Connection c WHERE c.workspaceId = :workspaceId AND " + HOLDS_DATA)
    List<IntegrationKind> findKindsWithData(long workspaceId);

    /** The active connection first, then the ended ones, the latest erasure date first. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery$ConnectionView(
                c.id, c.kind, c.state, c.providerAccountId, c.displayName)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.kind = :kind AND
            """ + HOLDS_DATA + """
            ORDER BY
                CASE WHEN c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
                     THEN 0 ELSE 1 END,
                c.eraseAfter DESC,
                c.id DESC
            """)
    List<ConnectionView> findViewsWithData(long workspaceId, IntegrationKind kind);

    @Query("""
            SELECT COUNT(c) > 0 FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.kind = :kind
              AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
            """)
    boolean hasActive(long workspaceId, IntegrationKind kind);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections$EndedConnection(
                c.lifecycleGeneration, c.eraseAfter)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.id = :connectionId
              AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED
            """)
    Optional<EndedConnection> findEnded(long workspaceId, long connectionId);

    /**
     * Loads the settings of every connection, so one that this server cannot read fails the call. A rule that needs one
     * tool, or no settings, asks a narrower query.
     */
    @Query("SELECT c FROM Connection c WHERE c.workspaceId = :workspaceId")
    List<Connection> findByWorkspaceId(@Param("workspaceId") long workspaceId);

    List<Connection> findByWorkspaceIdAndKind(long workspaceId, IntegrationKind kind);

    List<Connection> findByWorkspaceIdAndKindIn(long workspaceId, Collection<IntegrationKind> kinds);

    /** An ended connection whose data is still stored. An active one can have a date that an older server left. */
    record KeptData(IntegrationKind kind, @Nullable String providerAccountId, Instant eraseAfter) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$KeptData(
                c.kind, c.providerAccountId, c.eraseAfter)
            FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.eraseAfter IS NOT NULL
              AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED
            """)
    List<KeptData> findKeptData(long workspaceId);

    @Query("""
            SELECT count(c) > 0 FROM Connection c
            WHERE c.workspaceId = :workspaceId
              AND c.kind = :kind AND c.root.type = :type
              AND (c.origin, c.root.nativeId) = (:origin, :nativeId)
              AND c.providerAccountId IS NOT NULL
              AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED
              AND c.eraseAfter <= :now
            """)
    boolean erasingInstallation(
            long workspaceId, IntegrationKind kind, String origin, AccountType type, long nativeId, Instant now);

    /**
     * Ids of every workspace holding a Connection of the given kind in the given state — the cross-workspace
     * fan-out a periodic sync scheduler enumerates. The emitted SQL selects {@code workspace_id}, so it
     * satisfies the tenancy inspector without a bypass.
     */
    @Query("SELECT DISTINCT c.workspaceId FROM Connection c WHERE c.kind = :kind AND c.state = :state")
    List<Long> findWorkspaceIdsByKindAndState(
            @Param("kind") IntegrationKind kind, @Param("state") ConnectionState state);

    /** A connection that its provider removed and whose data is still stored. */
    record AwaitingErasure(long workspaceId, long connectionId, IntegrationKind kind) {}

    /**
     * The removed connections whose erasure date has come, in every workspace, the oldest date first. The emitted SQL
     * selects {@code workspace_id}, so it satisfies the tenancy inspector without a bypass.
     */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$AwaitingErasure(
                c.workspaceId, c.id, c.kind)
            FROM Connection c
            WHERE c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED
              AND c.eraseAfter <= :now
            ORDER BY c.eraseAfter, c.id
            """)
    List<AwaitingErasure> findDueErasures(@Param("now") Instant now);

    /** The workspaces that ever had a connection to one of these accounts at the provider, in any state. */
    @Query("""
            SELECT DISTINCT new de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery$AccountWorkspace(
                c.workspaceId, c.providerAccountId)
            FROM Connection c WHERE c.kind = :kind AND c.providerAccountId IN :providerAccountIds
            """)
    List<StoredConnectionQuery.AccountWorkspace> findWorkspacesOfAccounts(
            IntegrationKind kind, Collection<String> providerAccountIds);

    /** The workspaces that store data of a connection of this kind. */
    @Query("SELECT DISTINCT c.workspaceId FROM Connection c WHERE c.kind = :kind AND " + HOLDS_DATA)
    List<Long> findWorkspaceIdsWithData(IntegrationKind kind);

    /** A connection whose data is stored, and whether it is active. */
    record DataHolder(long workspaceId, ConnectionState state) {}

    /** The connections to this account at the provider whose data is stored, in every workspace. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository$DataHolder(
                c.workspaceId, c.state)
            FROM Connection c
            WHERE c.kind = :kind AND c.providerAccountId = :providerAccountId AND
            """ + HOLDS_DATA)
    List<DataHolder> findDataHolders(IntegrationKind kind, String providerAccountId);

    /** When the workspace's latest connection whose data is still stored was removed; null without one. */
    @Query("""
            SELECT max(c.updatedAt) FROM Connection c
            WHERE c.workspaceId = :workspaceId AND c.kind = :kind AND c.eraseAfter IS NOT NULL
              AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.DISCONNECTED
            """)
    @Nullable
    Instant findRemovedAt(@Param("workspaceId") long workspaceId, @Param("kind") IntegrationKind kind);

    /**
     * Ids of the workspaces holding a {@code kind} connection in {@code state} for one provider instance — how a
     * provider-side id such as a Slack team resolves to its tenant. Cross-workspace by design; selecting
     * {@code workspace_id} satisfies the tenancy inspector without a bypass.
     */
    @Query("""
            SELECT c.workspaceId FROM Connection c
             WHERE c.kind = :kind AND c.providerAccountId = :providerAccountId AND c.state = :state
            """)
    List<Long> findWorkspaceIdsByKindAndProviderAccountIdAndState(
            @Param("kind") IntegrationKind kind,
            @Param("providerAccountId") String providerAccountId,
            @Param("state") ConnectionState state,
            Limit limit);

    /**
     * The workspace whose active connection has this App installation, else the latest that had it. Only one kind has a
     * value in the column ({@code ck_connection_provider_ids}), so the query names none.
     */
    @Query("""
            SELECT c.workspaceId FROM Connection c
            WHERE c.config.installationId = :installationId
            ORDER BY CASE
                       WHEN c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE THEN 0
                       ELSE 1
                     END,
                     c.id DESC
            LIMIT 1
            """)
    Optional<Long> findInstallationWorkspaceId(long installationId);

    @WorkspaceAgnostic("GitHub answers for an App installation, and the installation finds its one connection")
    @Query("""
            SELECT c FROM Connection c
            WHERE c.config.installationId = :installationId
              AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE
            """)
    Optional<Connection> findActiveByInstallation(long installationId);

    interface ActiveGrantRow {
        long getId();

        long getLifecycleGeneration();

        long getCredentialsGeneration();

        long getVersion();
    }

    /**
     * Records that exactly this ciphertext could not be read, and only once: a credential replaced
     * since the failed read has a different ciphertext and is left alone. The record advances the
     * version, so an entity loaded before it and flushed after it fails its optimistic check instead
     * of silently writing the stale value back. It never waits on the target row: a row another
     * transaction holds locked — as disconnect does while it revokes the credential it just read — is
     * skipped, and the record is left for a later read.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
                    UPDATE connection
                    SET credentials_reencryption_failed_at = :at, version = version + 1
                    WHERE workspace_id = :workspaceId
                      AND id = (
                          SELECT id FROM connection
                          WHERE id = :id
                            AND workspace_id = :workspaceId
                            AND credentials_encrypted = :ciphertext
                            AND credentials_reencryption_failed_at IS NULL
                          FOR UPDATE SKIP LOCKED)
                    """, nativeQuery = true)
    int markCredentialsUnreadable(
            @Param("id") Long id,
            @Param("workspaceId") Long workspaceId,
            @Param("ciphertext") byte[] ciphertext,
            @Param("at") Instant at);

    /** Clears the record once the same ciphertext reads again, as after the right key is restored. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
                    UPDATE connection
                    SET credentials_reencryption_failed_at = NULL, version = version + 1
                    WHERE workspace_id = :workspaceId
                      AND id = (
                          SELECT id FROM connection
                          WHERE id = :id
                            AND workspace_id = :workspaceId
                            AND credentials_encrypted = :ciphertext
                            AND credentials_reencryption_failed_at IS NOT NULL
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

    interface StoredAccount {
        Long getConnectionId();

        String getAccountId();
    }

    /** The provider's ID of the account that each token connection of the workspace stores. */
    @Query(
            value = "SELECT id AS \"connectionId\", config->>'accountId' AS \"accountId\" FROM connection"
                    + " WHERE workspace_id = :workspaceId AND config->>'accountId' IS NOT NULL",
            nativeQuery = true)
    List<StoredAccount> findStoredAccounts(@Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic("A person's export and erasure find each workspace whose token connection stores their account")
    @Query(
            value = "SELECT DISTINCT workspace_id FROM connection WHERE kind = :kind AND server_url = :serverUrl"
                    + " AND config->>'accountId' = :accountId ORDER BY workspace_id",
            nativeQuery = true)
    List<Long> findWorkspaceIdsByStoredAccount(
            @Param("kind") String kind, @Param("serverUrl") String serverUrl, @Param("accountId") String accountId);

    @WorkspaceAgnostic(
            "A person's export and erasure leave out each workspace whose token connection stores another account")
    @Query(
            value =
                    "SELECT DISTINCT workspace_id FROM connection WHERE workspace_id = ANY(:workspaceIds) AND kind = :kind"
                            + " AND server_url = :serverUrl AND config->>'accountId' <> :accountId",
            nativeQuery = true)
    List<Long> findWorkspaceIdsOfAnotherAccount(
            @Param("workspaceIds") Long[] workspaceIds,
            @Param("kind") String kind,
            @Param("serverUrl") String serverUrl,
            @Param("accountId") String accountId);

    @Query("SELECT c.id FROM Connection c WHERE c.workspaceId = :workspaceId AND c.kind IN :kinds ORDER BY c.id")
    List<Long> findIdsByWorkspaceIdAndKindIn(long workspaceId, Collection<IntegrationKind> kinds);

    /** Also removes the ID of the account that a token connection reads: the provider names the login for it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query(
            value =
                    "UPDATE connection SET display_name = :label, config = config - 'accountId', version = version + 1"
                            + " , root_native_id = NULL, root_type = NULL, root_path = NULL, root_management_url = NULL"
                            + " WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS bigint[]))"
                            + " AND (display_name IS DISTINCT FROM :label OR config->'accountId' IS NOT NULL OR root_native_id IS NOT NULL)",
            nativeQuery = true)
    int eraseLogin(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids, @Param("label") String label);

    long countByWorkspaceIdAndIdInAndKindIn(long workspaceId, Collection<Long> ids, Collection<IntegrationKind> kinds);
}
