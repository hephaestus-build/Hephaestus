package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        schema = "figma",
        name = "member_grant",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_figma_member_grant",
                        columnNames = {"workspace_id", "connection_id", "identity_id"}))
class FigmaMemberGrant {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "connection_id", nullable = false)
    private long connectionId;

    @Column(name = "identity_id", nullable = false)
    private long identityId;

    @Column(name = "app_id", nullable = false)
    private UUID appId;

    @Column(nullable = false)
    private long lifecycle;

    @Column(nullable = false)
    private long revision;

    @Column(name = "state_hash", length = 64)
    private @Nullable String stateHash;

    @Column(name = "state_expires_at")
    private @Nullable Instant stateExpiresAt;

    @Column(name = "credentials_encrypted")
    private byte @Nullable [] credentialsEncrypted;

    @Column(name = "key_version")
    private @Nullable Integer keyVersion;

    @Column(name = "renewing_until")
    private @Nullable Instant renewingUntil;
}
