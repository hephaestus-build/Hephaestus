package de.tum.cit.aet.hephaestus.context.evidence.pin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Deletion keeps the random address until object storage confirms removal of all versions. */
@Entity
@Table(
        name = "artifact",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_artifact_request",
                    columnNames = {"workspace_id", "request_key"})
        },
        indexes = @Index(name = "idx_artifact_expiry", columnList = "state,expires_at"))
@IdClass(Artifact.Key.class)
class Artifact {
    public record Key(long workspaceId, UUID id) implements Serializable {}

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    private UUID id;

    @Column(name = "request_key", length = 64, nullable = false)
    private String requestKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Nullable
    @Column(name = "unreferenced_at")
    private Instant unreferencedAt;

    @Nullable
    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "state", length = 16, nullable = false)
    private String state;

    @Nullable
    @Column(name = "review_id")
    private UUID reviewId;

    @Nullable
    @Column(name = "object_version", columnDefinition = "text")
    private String objectVersion;

    @Nullable
    @Column(name = "erased_at")
    private Instant erasedAt;

    @Nullable
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", columnDefinition = "jsonb")
    private JsonNode metadata;

    @Column(name = "object_key", columnDefinition = "bytea")
    private byte @Nullable [] objectKey;

    protected Artifact() {}
}
