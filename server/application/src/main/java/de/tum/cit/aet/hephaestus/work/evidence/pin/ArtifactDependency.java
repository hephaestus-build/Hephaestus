package de.tum.cit.aet.hephaestus.work.evidence.pin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One origin-qualified source or one person. Source order is part of the adapter's authorization proof. */
@Entity
@Table(
        name = "artifact_dependency",
        indexes = {
            @Index(name = "idx_artifact_dependency_person", columnList = "account_id,workspace_id,artifact_id"),
            @Index(name = "idx_artifact_dependency_source", columnList = "workspace_id,source_key,artifact_id")
        })
@IdClass(ArtifactDependency.Key.class)
class ArtifactDependency {
    public record Key(long workspaceId, UUID artifactId, int ordinal) implements Serializable {}

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "artifact_id", nullable = false)
    private UUID artifactId;

    @Id
    @Column(name = "ordinal", nullable = false)
    private int ordinal;

    @Nullable
    @Column(name = "account_id")
    private Long accountId;

    @Nullable
    @Column(name = "source_key", columnDefinition = "text")
    private String sourceKey;

    protected ArtifactDependency() {}
}
