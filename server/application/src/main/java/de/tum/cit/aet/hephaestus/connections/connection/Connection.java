package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import jakarta.persistence.Column;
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
import java.util.Objects;
import java.util.Optional;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * The central integration aggregate.
 *
 * <p>One row per (workspace, kind, instance_key). Multi-instance supported — a workspace
 * may have two GitHub orgs as two Connection rows, distinct instance_key values.
 *
 * <p>Config is a sealed JSONB column. Credentials are an opaque AES-GCM-encrypted blob.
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

    @Column(name = "instance_key", length = 128)
    @Nullable
    private String instanceKey;

    @Nullable
    @Column(name = "outline_origin", length = 512)
    private String outlineOrigin;

    @Column(name = "display_name", length = 256)
    @Nullable
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private IntegrationState state = IntegrationState.UNINSTALLED;

    /** Only this object, and never its stored row, says so: the transaction that creates a connection activates it. */
    @Transient
    private boolean neverConnected;

    @Column(name = "state_reason", length = 512)
    @Nullable
    private String stateReason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config", columnDefinition = "jsonb", nullable = false)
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

    // Changes whenever the connection starts or ends.
    @Column(name = "lifecycle_generation", nullable = false)
    @ColumnDefault("0")
    private long lifecycleGeneration;

    // Changes whenever the stored credential value changes, never on key rotation.
    @Column(name = "credentials_generation", nullable = false)
    @ColumnDefault("0")
    private long credentialsGeneration;

    // The lifecycle generation whose provider resources were captured for removal.
    @Column(name = "provider_repair_capture_generation")
    private @Nullable Long providerRepairCaptureGeneration;

    // Set by a disconnect that left a credential, an installation or a webhook at the provider; cleared once removed.
    @Column(name = "provider_teardown_requested_at")
    private @Nullable Instant providerTeardownRequestedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private @Nullable Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private @Nullable Instant updatedAt;

    @Version
    @Column(nullable = false)
    @ColumnDefault("0")
    private Long version = 0L;

    @Enumerated(EnumType.STRING)
    @Column(name = "attention_problem", length = 32)
    private @Nullable Problem attentionProblem;

    @Column(name = "attention_revision", nullable = false)
    @ColumnDefault("0")
    private long attentionRevision;

    public @Nullable Problem getAttentionProblem() {
        return attentionProblem;
    }

    public long getAttentionRevision() {
        return attentionRevision;
    }

    /** A new token supersedes pending alerts for the old one, even before the provider answers. */
    void supersedeCredentialProblem() {
        if (attentionProblem == Problem.CREDENTIAL_REVOKED || attentionProblem == Problem.CREDENTIAL_EXPIRING) {
            changeAttention(null);
        }
    }

    void changeAttention(@Nullable Problem problem) {
        attentionProblem = problem;
        attentionRevision++;
    }

    protected Connection() {}

    public Connection(long workspaceId, IntegrationKind kind, @Nullable String instanceKey, ConnectionConfig config) {
        this.workspaceId = workspaceId;
        this.kind = kind;
        this.instanceKey = instanceKey;
        this.config = config;
        this.outlineOrigin = configuredOutlineOrigin(config);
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
        return new IntegrationRef(kind, workspaceId, instanceKey);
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
    public String getOutlineOrigin() {
        return outlineOrigin;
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

    @Nullable
    public String getStateReason() {
        return stateReason;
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

    /**
     * When the credential this connection runs on was first found unreadable, or null while it reads
     * or while nothing runs on it. A GitHub App connection runs on its installation id and the app's
     * own key; the blob it stores is installation identity that the rotation job may quarantine but
     * that no request needs, so it is never reported as a state of the connection.
     */
    @Nullable
    public Instant credentialsUnreadableSince() {
        return config instanceof ConnectionConfig.GitHubAppConfig ? null : credentialsRotationFailedAt;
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

    void connect(ConnectAuthority authority, @Nullable String reason) {
        requireConnectable(authority);
        changeState(IntegrationState.ACTIVE, reason);
        neverConnected = false;
    }

    void end(@Nullable String reason) {
        if (state == IntegrationState.UNINSTALLED) {
            throw new IllegalStateException("Connection " + id + " is not active.");
        }
        changeState(IntegrationState.UNINSTALLED, reason);
    }

    private void changeState(IntegrationState next, @Nullable String reason) {
        state = next;
        stateReason = reason;
        lifecycleGeneration++;
        // An alert that still waits for delivery asks for a repair that a disconnected connection no longer offers.
        if (next == IntegrationState.UNINSTALLED) attentionRevision++;
    }

    public void setConfig(ConnectionConfig config) {
        if (instanceKey != null && kind != null && this.config != null) {
            var previous = this.config.sourceNamespace(kind);
            var next = config.sourceNamespace(kind);
            if (previous.isPresent()
                    && next.isPresent()
                    && !ScmOrigin.of(previous.orElseThrow().serverUrl())
                            .equals(ScmOrigin.of(next.orElseThrow().serverUrl())))
                throw new IllegalStateException(
                        "A bound connection cannot change its provider instance. Create a new connection.");
        }
        this.config = config;
        outlineOrigin = configuredOutlineOrigin(config);
    }

    private static @Nullable String configuredOutlineOrigin(ConnectionConfig config) {
        return config instanceof ConnectionConfig.OutlineConfig outline
                ? ScmOrigin.of(outline.serverUrl()).orElse(null)
                : null;
    }

    /** Encrypts or clears this connection's credentials. */
    public void setCredentials(@Nullable CredentialBundle bundle, CredentialBundleConverter converter) {
        if (bundle != null && config instanceof ConnectionConfig.FigmaConfig)
            throw new IllegalArgumentException("A Figma connection cannot hold a workspace credential");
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

    public void detachProviderWebhook() {
        setConfig(config.withoutRegistrations());
    }

    public @Nullable Instant getProviderTeardownRequestedAt() {
        return providerTeardownRequestedAt;
    }

    /** Clears the credential and the provider ids that a disconnect leaves at the provider. */
    void releaseProviderFootprint(CredentialBundleConverter converter) {
        this.providerTeardownRequestedAt = null;
        setCredentials(null, converter);
        detachProviderWebhook();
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
     * at a {@code GitHubAppConfig} payload after a buggy mutator path. Pattern-matches on
     * the sealed {@link ConnectionConfig} hierarchy so adding a new subtype is a compile
     * error here, not a silent runtime mismatch.
     */
    @PrePersist
    @PreUpdate
    void assertKindMatchesConfigSubtype() {
        if (kind == null || config == null) {
            return;
        }
        IntegrationKind expected = switch (config) {
            case ConnectionConfig.GitHubAppConfig ignored -> IntegrationKind.GITHUB;
            case ConnectionConfig.GitHubPatConfig ignored -> IntegrationKind.GITHUB;
            case ConnectionConfig.GitLabConfig ignored -> IntegrationKind.GITLAB;
            case ConnectionConfig.SlackConfig ignored -> IntegrationKind.SLACK;
            case ConnectionConfig.OutlineConfig ignored -> IntegrationKind.OUTLINE;
            case ConnectionConfig.FigmaConfig ignored -> IntegrationKind.FIGMA;
        };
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
