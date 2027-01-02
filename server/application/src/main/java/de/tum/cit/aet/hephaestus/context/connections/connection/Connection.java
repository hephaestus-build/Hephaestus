package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.EncryptionContext;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AccessToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Question;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Waiting;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CompositeType;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * The central integration aggregate.
 *
 * <p>A workspace has one row for each account at a provider ({@link #getProviderAccountId}). Each connection keeps its
 * own grants and history when the workspace connects another account.
 *
 * <p>Each tool declares the type of its settings. {@link ConnectionConfigType} stores it. Credentials are an opaque AES-GCM-encrypted blob.
 */
@Entity
// META-INF/orm.xml maps the table constraints, including the keys of historical connections.
@Table(name = "connection")
public class Connection {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private @Nullable Long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(nullable = false, length = 48)
    private IntegrationKind kind;

    /** Only {@link #encryptionContext} reads this. A change makes the credential unreadable. */
    @Column(
            name = "credentials_associated_data",
            nullable = false,
            updatable = false,
            length = 128,
            comment = "Input of the encryption of credentials_encrypted (associated data, RFC 5116). "
                    + "Never change it: the credential becomes unreadable. "
                    + "It names nothing, and only the encryption reads it.")
    private String credentialsAssociatedData = UUID.randomUUID().toString();

    /** For queries. {@link #getProviderAccountId} answers for the settings that this object has now. */
    @Formula("COALESCE(cast(github_installation_id as text), cast(gitlab_group_id as text), provider_team_id)")
    @SuppressWarnings("UnusedVariable") // JPQL names it
    private @Nullable String providerAccountId;

    /** A designated roster sets roles only while the workspace admits its people. */
    @Formula("sets_roles AND people_can_join")
    @SuppressWarnings("UnusedVariable") // JPQL names it
    private boolean setsRoles;

    /** The canonical origin of the server that the config names, for comparisons. Null when it names none. */
    @Column(length = 512)
    private @Nullable String origin;

    @Column(name = "server_id")
    private @Nullable Long serverId;

    public @Nullable UUID getAppId() {
        return config.oauthAppId();
    }

    public @Nullable Long getServerId() {
        return serverId;
    }

    void bindServer(@Nullable Long id) {
        serverId = id;
    }

    @Column(name = "display_name", length = 256)
    @Nullable
    private String displayName;

    /** Only an account confirmed on this connection's server has a root. Its path may change. */
    @Embeddable
    public record Root(
            @Column(name = "root_native_id") long nativeId,

            @Enumerated(EnumType.STRING) @Column(name = "root_type", length = 10)
            AccountType type,

            @Column(name = "root_path", columnDefinition = "text")
            String path,

            @Column(name = "root_management_url", columnDefinition = "text") @Nullable
            String managementUrl) {
        public Root {
            if (nativeId <= 0 || path.isBlank()) throw new IllegalArgumentException("Invalid source account");
        }
    }

    @Embedded
    private @Nullable Root root;

    public @Nullable Root getRoot() {
        return root;
    }

    void confirmRoot(Root confirmed) {
        if (root != null && (root.nativeId() != confirmed.nativeId() || root.type() != confirmed.type())) {
            throw new IllegalArgumentException("A different source account needs a new connection");
        }
        root = confirmed;
    }

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ConnectionState state = ConnectionState.DISCONNECTED;

    /** Only this object, and never its stored row, says so: the transaction that creates a connection activates it. */
    @Transient
    private boolean neverConnected;

    @Embedded
    @CompositeType(ConnectionConfigType.class)
    private ConnectionConfig config;

    @Column(name = "credentials_encrypted")
    private byte @Nullable [] credentialsEncrypted;

    @Column(name = "credentials_alg", length = 64)
    @Nullable
    private String credentialsAlg;

    @Column(name = "credentials_key_version")
    @Nullable
    private Integer credentialsKeyVersion;

    /**
     * Names the stored token if Hephaestus renews it ({@link ConnectionConfig#renewsToken}), without telling it. No two
     * active connections to one server hold the same one ({@code uq_connection_one_active_holder_per_token}). It is null
     * also for a credential that an earlier version stored, until {@link SharedTokens} has read it.
     */
    @Column(name = "token_digest", length = 64)
    private @Nullable String tokenDigest;

    @Column(name = "credentials_reencryption_failed_at")
    @Nullable
    private Instant credentialsReencryptionFailedAt;

    /**
     * When a server was about to ask the provider for a new token with the stored one. A value says that the result of
     * that request is not known.
     */
    @Column(name = "credentials_renewal_sent_at")
    private @Nullable Instant credentialsRenewalSentAt;

    /**
     * Since when an admin holds the connection: nothing is read, reviewed or written through it, and what is stored
     * stays. Only an active connection is paused.
     */
    @Column(name = "paused_at")
    private @Nullable Instant pausedAt;

    /** The account that paused the connection. An erasure of the person clears it and leaves the pause. */
    @Column(name = "paused_by")
    private @Nullable Long pausedBy;

    public boolean isPaused() {
        return pausedAt != null;
    }

    void pause(Instant now, long accountId) {
        if (state != ConnectionState.ACTIVE) throw new IllegalStateException("Connection " + id + " is not active.");
        pausedAt = now;
        pausedBy = accountId;
    }

    void resume() {
        pausedAt = null;
        pausedBy = null;
    }

    /** When the connection last became active. A credential change or a disconnect leaves it. */
    @Column(name = "activated_at")
    private @Nullable Instant activatedAt;

    @Column(name = "repository_selection_generation", nullable = false)
    @ColumnDefault("0")
    private long repositorySelectionGeneration;

    void selectionChanged() {
        repositorySelectionGeneration++;
    }

    // Changes whenever the connection starts or ends.
    @Column(name = "lifecycle_generation", nullable = false)
    @ColumnDefault("0")
    private long lifecycleGeneration;

    // Changes whenever the stored credential value changes, never on key rotation.
    @Column(name = "credentials_generation", nullable = false)
    @ColumnDefault("0")
    private long credentialsGeneration;

    /**
     * The authorization generation of a Slack connection (ADR 0134). A trigger raises it for a change of state,
     * lifecycle, credential or team. Connections also raises it when the workspace leaves ACTIVE.
     */
    @Column(name = "authorization_generation", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("1")
    private long authorizationGeneration;

    /**
     * Counts the changes of the access that a GitHub or GitLab connection reads repositories with: its credential, its
     * start and end, its server, and a problem that stops its sync. A database trigger raises it in the write that
     * makes the change. Other modules read it in the view {@code active_connection}.
     */
    @Column(name = "repository_access_generation", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("1")
    private long repositoryAccessGeneration;

    /** The time of the last such change, or of the creation. An older row has none until its first change. */
    @Column(name = "repository_access_changed_at", insertable = false, updatable = false)
    private @Nullable Instant repositoryAccessChangedAt;

    // The lifecycle generation whose provider resources were captured for removal.
    @Column(name = "provider_resource_cleanup_recorded_for_generation")
    private @Nullable Long providerResourceCleanupsRecordedForGeneration;

    // Set by a disconnect that left a credential, an installation or a webhook at the provider; cleared once removed.
    @Column(name = "provider_resource_cleanup_requested_at")
    private @Nullable Instant providerResourceCleanupRequestedAt;

    // Set when the connection ends: the local data stays until this date, and the erasure or a reconnect clears it.
    // An older server can leave it on a connection that it reconnected, so it counts only while DISCONNECTED.
    @Column(name = "erase_after")
    private @Nullable Instant eraseAfter;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private @Nullable Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private @Nullable Instant updatedAt;

    /**
     * A primitive, so that the repository takes a connection without an ID as new and stores this object. It would merge
     * a boxed zero into a copy, which loses {@link #neverConnected}.
     */
    @Version
    @Column(nullable = false)
    @ColumnDefault("0")
    private long version;

    // The last check of the webhooks that did not confirm each one, or null in all four. ConnectionWebhooks writes them
    // without a new version, because a wait changes nothing that another writer decides about.
    @Column(name = "webhook_check_tries", insertable = false, updatable = false)
    private @Nullable Integer webhookCheckTries;

    @Column(name = "webhook_check_next_at", insertable = false, updatable = false)
    private @Nullable Instant webhookCheckNextAt;

    @Column(name = "webhook_check_generation", insertable = false, updatable = false)
    private @Nullable Long webhookCheckGeneration;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "webhook_check_projects", insertable = false, updatable = false)
    private long @Nullable [] webhookCheckProjects;

    /** What was reported about this connection, at most once for each type. The types do not exclude each other. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    @ColumnDefault("'{}'")
    private Map<ConnectionProblemType, ReportedProblem> problems = Map.of();

    @Column(name = "problems_revision", nullable = false)
    @ColumnDefault("0")
    private long problemsRevision;

    /**
     * @param since when Hephaestus found the problem, or {@code null} when an earlier release did not record it
     * @param revision tells an alert about this report from an alert about an earlier one of the same type
     * @param projectIds the projects at the provider that have the problem. Empty when the whole connection has it
     * @param announced whether an event told about the problem. Only the page shows one that can still end by itself
     */
    public record ReportedProblem(@Nullable Instant since, long revision, Set<Long> projectIds, Boolean announced) {
        public ReportedProblem {
            // A row of an earlier release has no projects, and that release announced every problem.
            projectIds = projectIds == null ? Set.of() : Set.copyOf(projectIds);
            announced = announced == null || announced;
        }
    }

    public boolean hasReported(ConnectionProblemType type) {
        return problems.containsKey(type);
    }

    /** The projects whose webhook is not confirmed. Empty without such a problem, and when no webhook is confirmed. */
    public Set<Long> projectsWithoutWebhook() {
        var refused = problems.get(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        return refused == null ? Set.of() : refused.projectIds();
    }

    Map<ConnectionProblemType, ReportedProblem> getProblems() {
        return problems;
    }

    public long getProblemsRevision() {
        return problemsRevision;
    }

    void reportProblem(ConnectionProblemType type, Instant since) {
        var next = new HashMap<>(problems);
        next.put(type, new ReportedProblem(since, ++problemsRevision, Set.of(), true));
        problems = Map.copyOf(next);
    }

    /** Whether a problem of this type is reported and an event told about it. */
    boolean hasAnnounced(ConnectionProblemType type) {
        var reported = problems.get(type);
        return reported != null && reported.announced();
    }

    /**
     * Shows that the webhooks of these projects are not confirmed, or none of the connection. A problem that is already
     * reported keeps its start and its revision, so the alert about it stays the current one.
     *
     * @param announced whether an event tells about it now. One that was announced stays so
     */
    ReportedProblem reportUnconfirmedWebhooks(Set<Long> projectIds, Instant now, boolean announced) {
        var earlier = problems.get(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        var reported = earlier == null
                ? new ReportedProblem(now, ++problemsRevision, projectIds, announced)
                : new ReportedProblem(
                        earlier.since(), earlier.revision(), projectIds, earlier.announced() || announced);
        var next = new HashMap<>(problems);
        next.put(ConnectionProblemType.WEBHOOK_UNAVAILABLE, reported);
        problems = Map.copyOf(next);
        return reported;
    }

    void endProblems(ConnectionProblemType... types) {
        var next = new HashMap<>(problems);
        if (!next.keySet().removeAll(Set.of(types))) return;
        problemsRevision++;
        problems = Map.copyOf(next);
    }

    /** What the provider said about its deliveries is about one registration of its webhooks. A new one starts without it. */
    public void endDeliveryProblems() {
        endProblems(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, ConnectionProblemType.WEBHOOK_HTTP_ERROR);
    }

    /** What is wrong with this connection now, or {@code null}. */
    public @Nullable ConnectionProblem problem() {
        return ConnectionProblems.first(
                new ConnectionProblems.Facts(state, config.credentialUse(), credentialsReencryptionFailedAt, problems));
    }

    protected Connection() {}

    public Connection(long workspaceId, IntegrationKind kind, ConnectionConfig config) {
        this.workspaceId = workspaceId;
        this.kind = kind;
        this.config = config;
        this.origin = config.sourceOrigin(kind).orElse(null);
        this.neverConnected = true;
    }

    public WorkspaceConnectionRef toRef() {
        return new WorkspaceConnectionRef(kind, workspaceId, getProviderAccountId(), getId());
    }

    public Long getId() {
        return Objects.requireNonNull(id, "Connection has not been persisted");
    }

    public long getWorkspaceId() {
        return workspaceId;
    }

    public IntegrationKind getKind() {
        return kind;
    }

    /** The account at the provider, or null while the settings name none, as for a GitHub token. */
    @Nullable
    public String getProviderAccountId() {
        return config.providerAccountId();
    }

    /** Refuses a confirmation of the provider that names another account than this connection's, or none. */
    void requireAccount(@Nullable String confirmedAccountId) {
        if (confirmedAccountId == null || !confirmedAccountId.equals(getProviderAccountId()))
            throw new IllegalArgumentException(
                    "The provider confirmed another account than the one of connection " + getId());
    }

    @Nullable
    public String getOrigin() {
        return origin;
    }

    @Nullable
    public String getDisplayName() {
        return displayName;
    }

    public ConnectionState getState() {
        return state;
    }

    /** What {@link ConnectionLife} decides from. */
    ConnectionLife.Facts life() {
        return new ConnectionLife.Facts(
                state == ConnectionState.ACTIVE, neverConnected, lifecycleGeneration, getEraseAfter());
    }

    public ConnectionConfig getConfig() {
        return config;
    }

    public byte @Nullable [] getCredentialsEncrypted() {
        return credentialsEncrypted;
    }

    @Nullable
    public String getCredentialsAlg() {
        return credentialsAlg;
    }

    @Nullable
    public Integer getCredentialsKeyVersion() {
        return credentialsKeyVersion;
    }

    @Nullable
    public Instant getCredentialsReencryptionFailedAt() {
        return credentialsReencryptionFailedAt;
    }

    public Instant getCreatedAt() {
        return Objects.requireNonNull(createdAt, "Connection has not been persisted");
    }

    public Instant getUpdatedAt() {
        return Objects.requireNonNull(updatedAt, "Connection has not been persisted");
    }

    public Long getVersion() {
        return version;
    }

    public void setDisplayName(@Nullable String displayName) {
        this.displayName = displayName;
    }

    /** {@link ConnectionLife#connect} decides whether it may. */
    void connect(Instant now) {
        if (state == ConnectionState.ACTIVE) {
            throw new IllegalStateException("Connection " + id + " cannot change from " + state + " to ACTIVE.");
        }
        changeState(ConnectionState.ACTIVE);
        activatedAt = now;
        neverConnected = false;
    }

    void end() {
        if (state == ConnectionState.DISCONNECTED) {
            throw new IllegalStateException("Connection " + id + " is not active.");
        }
        changeState(ConnectionState.DISCONNECTED);
    }

    private void changeState(ConnectionState next) {
        state = next;
        eraseAfter = null;
        resume();
        lifecycleGeneration++;
        // An alert that still waits for delivery asks for a repair that a disconnected connection no longer offers.
        if (next == ConnectionState.DISCONNECTED) problems = Map.of();
    }

    /** When the data of the ended connection is due for its erasure; null when nothing waits for an erasure. */
    public @Nullable Instant getEraseAfter() {
        return state == ConnectionState.DISCONNECTED ? eraseAfter : null;
    }

    void keepDataUntil(Instant date) {
        if (state != ConnectionState.DISCONNECTED)
            throw new IllegalStateException("Only an ended connection waits for its erasure");
        eraseAfter = date;
    }

    void finishErasure() {
        eraseAfter = null;
    }

    public void setConfig(ConnectionConfig config) {
        if (!admitsServerOf(config))
            throw new IllegalStateException(
                    "A bound connection cannot change its provider instance. Create a new connection.");
        if (root != null
                && (!Objects.equals(origin, config.sourceOrigin(kind).orElse(null))
                        || (this.config.tokenAccountId() != null
                                && !Objects.equals(this.config.tokenAccountId(), config.tokenAccountId()))
                        || (config.tokenAccountId() != null
                                && !Long.toString(root.nativeId()).equals(config.tokenAccountId()))
                        || !Objects.equals(this.config.providerAccountId(), config.providerAccountId()))) {
            throw new IllegalArgumentException("A different source account needs a new connection");
        }
        this.config = config;
        origin = config.sourceOrigin(kind).orElse(null);
    }

    /**
     * Whether this connection may take the server address of {@code next}. A connection keeps its address. A
     * disconnected connection to a team may take a new one: the team keeps its ID when its server moves. It connects
     * again only after everything that came from the old address is erased: such a connection never gets a later erasure
     * date, so {@link ConnectionLifecycle#requireNothingToErase} refuses it until then.
     */
    public boolean admitsServerOf(ConnectionConfig next) {
        boolean toATeam =
                config.accountLink().map(ConnectionConfig.AccountLink::teamId).isPresent();
        if (toATeam && state == ConnectionState.DISCONNECTED) return true;
        var current = config.sourceServer(kind);
        var server = next.sourceServer(kind);
        return current.isEmpty() || server.isEmpty() || current.equals(server);
    }

    /** Encrypts or clears this connection's credentials. */
    public void setCredentials(@Nullable CredentialBundle bundle, CredentialBundleConverter converter) {
        this.credentialsGeneration++;
        this.credentialsRenewalSentAt = null;
        this.tokenDigest = digestOf(bundle);
        if (bundle == null) {
            this.credentialsEncrypted = null;
            this.credentialsAlg = null;
            this.credentialsKeyVersion = null;
            this.credentialsReencryptionFailedAt = null;
            return;
        }
        this.credentialsEncrypted = converter.encrypt(bundle, encryptionContext());
        this.credentialsAlg = CredentialBundleConverter.ALGORITHM_TAG;
        this.credentialsKeyVersion = converter.activeKeyVersion();
        this.credentialsReencryptionFailedAt = null;
    }

    @Nullable
    Instant getCredentialsRenewalSentAt() {
        return credentialsRenewalSentAt;
    }

    void recordRenewalSent(Instant now) {
        this.credentialsRenewalSentAt = now;
    }

    /** The result of the renewal is known. */
    void endRenewal() {
        this.credentialsRenewalSentAt = null;
    }

    /** The wait after a check that did not confirm each webhook. Null if the last check confirmed them, or none ran. */
    @Nullable
    Waiting webhookWait() {
        if (webhookCheckTries == null
                || webhookCheckNextAt == null
                || webhookCheckGeneration == null
                || webhookCheckProjects == null) return null;
        var projects = Arrays.stream(webhookCheckProjects).boxed().collect(Collectors.toSet());
        return new Waiting(new Question(webhookCheckGeneration, projects), webhookCheckTries, webhookCheckNextAt);
    }

    @Nullable
    String getTokenDigest() {
        return tokenDigest;
    }

    /** False also for a token that nobody compared yet, so a caller that renews it cannot end the token of another. */
    public boolean isOnlyTokenHolder() {
        return tokenDigest != null && !hasReported(ConnectionProblemType.CREDENTIAL_SHARED);
    }

    /** What {@link #getTokenDigest} is while this connection stores {@code credential}. */
    @Nullable
    String digestOf(@Nullable CredentialBundle credential) {
        return config.renewsToken() && credential instanceof AccessToken token
                ? TokenDigest.of(token.renewalSecret())
                : null;
    }

    /** For a token that a server stored which does not know the digest. The stored value stays. */
    void recordTokenDigest(String digest) {
        this.tokenDigest = digest;
    }

    /** Keeps the credential and the provider ids until {@link ConnectionProviderResourceCleanup} has removed them at the provider. */
    void requestProviderResourceCleanup(Instant requestedAt) {
        this.providerResourceCleanupRequestedAt = requestedAt;
    }

    void finishProviderCredentialRetention() {
        this.providerResourceCleanupRequestedAt = null;
    }

    public void markProviderOperationCaptured() {
        this.providerResourceCleanupsRecordedForGeneration = lifecycleGeneration;
    }

    public boolean providerOperationWasCaptured() {
        return Objects.equals(providerResourceCleanupsRecordedForGeneration, lifecycleGeneration);
    }

    public @Nullable Instant getProviderResourceCleanupRequestedAt() {
        return providerResourceCleanupRequestedAt;
    }

    /** Clears the credential that a disconnect retained. Its webhooks go with {@code ProviderResourceRegistrations}. */
    void releaseProviderFootprint(CredentialBundleConverter converter) {
        this.providerResourceCleanupRequestedAt = null;
        setCredentials(null, converter);
    }

    ConnectionAccessRestoredEvent accessRestored(boolean initial, @Nullable Instant readAfter) {
        return new ConnectionAccessRestoredEvent(getId(), workspaceId, kind, lifecycleGeneration, initial, readAfter);
    }

    /** What this row authorizes as it was loaded. {@link ConnectionLocks#hold} compares it with the stored row. */
    public ConnectionFencingToken fencingToken() {
        return new ConnectionFencingToken(getId(), kind, lifecycleGeneration, credentialsGeneration);
    }

    @Nullable
    public Instant getActivatedAt() {
        return activatedAt;
    }

    public long getLifecycleGeneration() {
        return lifecycleGeneration;
    }

    public long getCredentialsGeneration() {
        return credentialsGeneration;
    }

    /** The stored credential could not be read with the configured keys; cleared when it is replaced. */
    void markCredentialRotationFailed(Instant failedAt) {
        this.credentialsReencryptionFailedAt = failedAt;
    }

    /**
     * Whether credentials are stored, without touching a key. Presence must not depend on the running
     * key being the one that wrote the row: a credential it cannot read is a state to surface, not a
     * reason to fail whatever page asked.
     */
    public boolean hasCredentials() {
        return credentialsEncrypted != null;
    }

    /** Returns the decrypted credentials, if configured. */
    Optional<CredentialBundle> credentials(CredentialBundleConverter converter) {
        if (credentialsEncrypted == null) {
            return Optional.empty();
        }
        return Optional.of(converter.decrypt(credentialsEncrypted, encryptionContext(), credentialsKeyVersion));
    }

    /** The columns of a {@link StoredCredential} with its ID and its tool, for a query that adds its condition. */
    static final String SELECT_STORED_CREDENTIALS = """
            SELECT id, workspace_id AS "workspaceId", kind, credentials_encrypted AS "ciphertext",
                   credentials_key_version AS "keyVersion",
                   credentials_associated_data AS "credentialsAssociatedData"
            FROM connection
            """;

    /** The columns of a {@link StoredToken}, for a query that adds its condition. */
    static final String SELECT_STORED_TOKENS = """
            SELECT id, workspace_id AS "workspaceId", lifecycle_generation AS "lifecycleGeneration",
                   credentials_generation AS "credentialsGeneration", origin, credentials_encrypted AS "ciphertext",
                   credentials_key_version AS "keyVersion",
                   credentials_associated_data AS "credentialsAssociatedData",
                   token_digest AS "tokenDigest", jsonb_exists(problems, 'CREDENTIAL_SHARED') AS "reportedAsShared"
            FROM connection""";

    /** The columns that decrypt a stored credential. */
    public interface StoredCredential {
        long getWorkspaceId();

        byte[] getCiphertext();

        @Nullable
        Integer getKeyVersion();

        /** Only {@link Connection#encryptionContextOf} reads this. */
        String getCredentialsAssociatedData();
    }

    /** A stored credential without the settings and the problems of its row, so it is readable also if they are not. */
    public interface StoredToken extends StoredCredential {
        long getId();

        long getLifecycleGeneration();

        long getCredentialsGeneration();

        String getOrigin();

        @Nullable
        String getTokenDigest();

        boolean getReportedAsShared();
    }

    static CredentialBundle credentialOf(
            StoredCredential stored, IntegrationKind kind, CredentialBundleConverter converter) {
        return converter.decrypt(
                stored.getCiphertext(), encryptionContextOf(stored, kind.name()), stored.getKeyVersion());
    }

    static EncryptionContext encryptionContextOf(StoredCredential stored, String kind) {
        return EncryptionContext.forConnectionCredentials(
                stored.getWorkspaceId(), kind, stored.getCredentialsAssociatedData());
    }

    private EncryptionContext encryptionContext() {
        return EncryptionContext.forConnectionCredentials(workspaceId, kind.name(), credentialsAssociatedData);
    }

    /**
     * Guards against {@code (kind, config)} drift — e.g. a {@code kind=GITLAB} row pointing
     * at a {@code GitHubAppConfig} payload after a buggy mutator path.
     */
    @PrePersist
    @PreUpdate
    void assertKindMatchesConfigSubtype() {
        if (kind == null || config == null) {
            return;
        }
        IntegrationKind expected = config.kind();
        if (!kind.equals(expected)) {
            throw new IllegalStateException("Connection kind=" + kind
                    + " incompatible with config="
                    + config.getClass().getSimpleName()
                    + " (expected "
                    + expected
                    + ")");
        }
        kind.requireSameDeclaration(expected);
    }
}
