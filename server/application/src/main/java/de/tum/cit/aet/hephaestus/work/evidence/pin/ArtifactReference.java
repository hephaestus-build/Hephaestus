package de.tum.cit.aet.hephaestus.work.evidence.pin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@Entity
@Table(
        name = "artifact_reference",
        indexes = {
            @Index(name = "idx_artifact_reference_owner", columnList = "workspace_id,owner_kind,owner_id"),
            @Index(name = "idx_artifact_reference_reader", columnList = "workspace_id,authority"),
            @Index(name = "idx_artifact_reference_end", columnList = "workspace_id,owner_kind,trace_ended_at,owner_id")
        })
@IdClass(ArtifactReference.Key.class)
class ArtifactReference {
    public record Key(long workspaceId, UUID artifactId, String ownerKind, UUID ownerId) implements Serializable {}

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "artifact_id", nullable = false)
    private UUID artifactId;

    @Id
    @Column(name = "owner_kind", nullable = false, length = 16)
    private String ownerKind;

    @Id
    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;

    @Nullable
    @Column(name = "connection_id")
    private Long connectionId;

    @Nullable
    @Column(name = "item_id")
    private Long itemId;

    @Column(name = "authority", nullable = false, length = 64)
    private String authority;

    @Column(name = "read_at", nullable = false)
    private Instant readAt;

    @Nullable
    @Column(name = "finding_id")
    private UUID findingId;

    @Nullable
    @Column(name = "trace_ended_at")
    private Instant traceEndedAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "address", columnDefinition = "jsonb", nullable = false)
    private JsonNode address;

    protected ArtifactReference() {}
}
