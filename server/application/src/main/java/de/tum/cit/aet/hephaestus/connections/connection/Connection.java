package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblem;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import jakarta.persistence.Column;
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
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CompositeType;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * The central integration aggregate.
 *
 * <p>One row per (workspace, kind, instance_key). The comment of the column says what the key is for each provider. A
 * workspace keeps the rows of tools that it disconnected, and at most one GitHub or GitLab row is active
 * ({@code uq_connection_one_active_scm_per_workspace}).
 *
 * <p>Config is a sealed type. {@link ConnectionConfigType} stores it. Credentials are an opaque AES-GCM-encrypted blob.
 */
@Entity
@Table(
        name = "connection",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_connection",
                    columnNames = {"workspace_id", "kind", "instance_key"}),
            @UniqueConstraint(
                    name = "ux_connection_id_workspace",
                    columnNames = {"id", "workspace_id"}),
        })
public class Connection {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private @Nullable Long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 48)
    private IntegrationKind kind;

    @Column(
            name = "instance_key",
            length = 128,
            comment = "Tells two connections of one provider in one workspace apart: "
                    + "the installation ID of a GitHub App, pat for a GitHub token, the server URL of GitLab, the team ID of Slack or Outline. "
                    + "An old GitLab row adds a colon and its group ID. "
                    + "NULL only in an old row whose first sign-in never ended.")
    @Nullable
    private String instanceKey;

    /** The canonical origin of the server that the config names, for comparisons. Null when it names none. */
    @Column(length = 512)
    private @Nullable String origin;

    @Column(name = "display_name", length = 256)
    @Nullable
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private IntegrationState state = IntegrationState.UNINSTALLED;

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

    @Column(name = "credentials_rotation_failed_at")
    @Nullable
    private Instant credentialsRotationFailedAt;

    /** When the connection last became active. A credential change or a disconnect leaves it. */
    @Column(name = "activated_at")
    private @Nullable Instant activatedAt;

    // Changes whenever the connection starts or ends.
    @Column(name = "lifecycle_generation", nullable = false)
    @ColumnDefault("0")
    private long lifecycleGeneration;

    // Changes whenever the stored credential value changes, never on key rotation.
    @Column(name = "credentials_generation", nullable = false)
    @ColumnDefault("0")
    private long credentialsGeneration;

    /**
     * The authorization generation of a Slack connection (ADR 0134). Database triggers raise it in the write that
     * changes the state, the lifecycle, the credential or the team, or that takes the workspace out of ACTIVE.
     */
    @Column(name = "binding_generation", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("1")
    private long bindingGeneration;

    // The lifecycle generation whose provider resources were captured for removal.
    @Column(name = "provider_repair_capture_generation")
    private @Nullable Long providerRepairCaptureGeneration;

    // Set by a disconnect that left a credential, an installation or a webhook at the provider; cleared once removed.
    @Column(name = "provider_teardown_requested_at")
    private @Nullable Instant providerTeardownRequestedAt;

    // Set when the connection ends: the local data stays until this date, and the erasure or a reconnect clears it.
    // An older server can leave it on a connection that it reconnected, so it counts only while UNINSTALLED.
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

    /** What was reported about this connection, at most once for each type. The types do not exclude each other. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    @ColumnDefault("'{}'")
    private Map<ConnectionProblemType, ReportedProblem> problems = Map.of();

    @Column(name = "attention_revision", nullable = false)
    @ColumnDefault("0")
    private long attentionRevision;

    /**
     * @param since when Hephaestus found the problem, or {@code null} when an earlier release did not record it
     * @param revision tells an alert about this report from an alert about an earlier one of the same type
     */
    public record ReportedProblem(@Nullable Instant since, long revision) {}

    public boolean hasReported(ConnectionProblemType type) {
        return problems.containsKey(type);
    }

    Map<ConnectionProblemType, ReportedProblem> getProblems() {
        return problems;
    }

    public long getAttentionRevision() {
        return attentionRevision;
    }

    void reportProblem(ConnectionProblemType type, Instant since) {
        var next = new HashMap<>(problems);
        next.put(type, new ReportedProblem(since, ++attentionRevision));
        problems = Map.copyOf(next);
    }

    void endProblems(ConnectionProblemType... types) {
        var next = new HashMap<>(problems);
        if (!next.keySet().removeAll(Set.of(types))) return;
        attentionRevision++;
        problems = Map.copyOf(next);
    }

    /** What the provider said about its deliveries is about one registration of its hooks. A new one starts without it. */
    public void endDeliveryProblems() {
        endProblems(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, ConnectionProblemType.WEBHOOK_HTTP_ERROR);
    }

    /** What is wrong with this connection now, or {@code null}. */
    public @Nullable ConnectionProblem problem() {
        return ConnectionProblems.first(
                new ConnectionProblems.Facts(state, config.credentialUse(), credentialsRotationFailedAt, problems));
    }

    protected Connection() {}

    public Connection(long workspaceId, IntegrationKind kind, @Nullable String instanceKey, ConnectionConfig config) {
        this.workspaceId = workspaceId;
        this.kind = kind;
        this.instanceKey = instanceKey;
        this.config = config;
        this.origin = config.sourceOrigin(kind).orElse(null);
        this.neverConnected = true;
    }

    /**
     * Bind a vendor-supplied {@code instance_key} on a row that didn't have one yet. Throws if the row already
     * carries a different key — reconnecting an installation must reuse the existing
     * row to preserve audit history, not fork.
     */
    public void bindInstanceKey(String instanceKey) {
        if (instanceKey == null || instanceKey.isBlank()) {
            throw new IllegalArgumentException("instanceKey must be non-blank");
        }
        if (this.instanceKey == null) {
            this.instanceKey = instanceKey;
            return;
        }
        if (!this.instanceKey.equals(instanceKey)) {
            throw new IllegalStateException(
                    "Cannot rebind Connection " + id + " from instance_key=" + this.instanceKey + " to " + instanceKey);
        }
    }

    public IntegrationRef toRef() {
        return new IntegrationRef(kind, workspaceId, instanceKey, getId());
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

    @Nullable
    public String getInstanceKey() {
        return instanceKey;
    }

    @Nullable
    public String getOrigin() {
        return origin;
    }

    @Nullable
    public String getDisplayName() {
        return displayName;
    }

    public IntegrationState getState() {
        return state;
    }

    /** Whether this object is a new connection that the current transaction still has to activate. */
    boolean isNeverConnected() {
        return neverConnected;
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
    public Instant getCredentialsRotationFailedAt() {
        return credentialsRotationFailedAt;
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

    /**
     * A new connection needs no authority. A reconnect reuses the provider's key and the row, so one that ended needs a
     * new check at the provider.
     */
    void requireConnectable(ConnectAuthority authority) {
        if (state == IntegrationState.ACTIVE
                || (!neverConnected && authority != ConnectAuthority.CHECKED_AT_PROVIDER)) {
            throw new IllegalStateException("Connection " + id + " cannot change from " + state + " to ACTIVE.");
        }
    }

    void connect(ConnectAuthority authority, Instant now) {
        requireConnectable(authority);
        changeState(IntegrationState.ACTIVE);
        activatedAt = now;
        neverConnected = false;
    }

    void end() {
        if (state == IntegrationState.UNINSTALLED) {
            throw new IllegalStateException("Connection " + id + " is not active.");
        }
        changeState(IntegrationState.UNINSTALLED);
    }

    private void changeState(IntegrationState next) {
        state = next;
        eraseAfter = null;
        lifecycleGeneration++;
        // An alert that still waits for delivery asks for a repair that a disconnected connection no longer offers.
        if (next == IntegrationState.UNINSTALLED) problems = Map.of();
    }

    /** When the data of the ended connection is due for its erasure; null when nothing waits for an erasure. */
    public @Nullable Instant getEraseAfter() {
        return state == IntegrationState.UNINSTALLED ? eraseAfter : null;
    }

    void keepDataUntil(Instant date) {
        if (state != IntegrationState.UNINSTALLED)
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
        this.config = config;
        origin = config.sourceOrigin(kind).orElse(null);
    }

    /**
     * Whether this connection may take the server address of {@code next}. A bound connection keeps its address. A
     * disconnected connection whose key names an account, not a server, may take a new one: the account keeps its key
     * when its server moves. It connects again only after everything that came from the old address is erased: such a
     * connection never gets a later erasure date, so {@link ConnectionLifecycle#requireNothingToErase} refuses it until
     * then.
     */
    public boolean admitsServerOf(ConnectionConfig next) {
        boolean keyNamesAnAccount = config.accountLink(instanceKey)
                .map(ConnectionConfig.AccountLink::teamId)
                .isPresent();
        if (instanceKey == null || (keyNamesAnAccount && state == IntegrationState.UNINSTALLED)) return true;
        String server = next.sourceOrigin(kind).orElse(null);
        return origin == null || server == null || origin.equals(server);
    }

    /** Encrypts or clears this connection's credentials. */
    public void setCredentials(@Nullable CredentialBundle bundle, CredentialBundleConverter converter) {
        if (bundle != null && config.credentialUse() == ConnectionConfig.CredentialUse.NONE)
            throw new IllegalArgumentException("A connection of kind " + kind + " cannot hold a workspace credential");
        this.credentialsGeneration++;
        if (bundle == null) {
            this.credentialsEncrypted = null;
            this.credentialsAlg = null;
            this.credentialsKeyVersion = null;
            this.credentialsRotationFailedAt = null;
            return;
        }
        this.credentialsEncrypted = converter.encrypt(bundle, encryptionContext());
        this.credentialsAlg = CredentialBundleConverter.ALGORITHM_TAG;
        this.credentialsKeyVersion = converter.activeKeyVersion();
        this.credentialsRotationFailedAt = null;
    }

    /** Keeps the credential and the provider ids until {@link ProviderTeardown} has removed them at the provider. */
    void requestProviderTeardown(Instant requestedAt) {
        this.providerTeardownRequestedAt = requestedAt;
    }

    void finishProviderCredentialRetention() {
        this.providerTeardownRequestedAt = null;
    }

    public void markProviderRepairCaptured() {
        this.providerRepairCaptureGeneration = lifecycleGeneration;
    }

    public boolean providerRepairWasCaptured() {
        return Objects.equals(providerRepairCaptureGeneration, lifecycleGeneration);
    }

    public @Nullable Instant getProviderTeardownRequestedAt() {
        return providerTeardownRequestedAt;
    }

    /** Clears the credential that a disconnect retained. Its hooks go with {@code ProviderResourceRegistrations}. */
    void releaseProviderFootprint(CredentialBundleConverter converter) {
        this.providerTeardownRequestedAt = null;
        setCredentials(null, converter);
    }

    /** Re-encrypts the same credential under the active key; the stored value and its generation stay. */
    void reencryptCredentials(CredentialBundle bundle, CredentialBundleConverter converter) {
        this.credentialsEncrypted = converter.encrypt(bundle, encryptionContext());
        this.credentialsAlg = CredentialBundleConverter.ALGORITHM_TAG;
        this.credentialsKeyVersion = converter.activeKeyVersion();
        this.credentialsRotationFailedAt = null;
    }

    /** What this row authorizes as it was loaded. {@link ConnectionGrants#hold} compares it with the stored row. */
    public ConnectionGrant grant() {
        return new ConnectionGrant(getId(), kind, lifecycleGeneration, credentialsGeneration);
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
        this.credentialsRotationFailedAt = failedAt;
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

    private EncryptionContext encryptionContext() {
        return EncryptionContext.forConnectionCredentials(workspaceId, kind, instanceKey);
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
        if (kind != expected) {
            throw new IllegalStateException("Connection kind=" + kind
                    + " incompatible with config="
                    + config.getClass().getSimpleName()
                    + " (expected "
                    + expected
                    + ")");
        }
    }
}
