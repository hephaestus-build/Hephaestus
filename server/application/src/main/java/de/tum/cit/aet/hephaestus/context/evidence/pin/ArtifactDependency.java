package de.tum.cit.aet.hephaestus.context.evidence.pin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One origin-qualified source or one person. The sources count up from 1, and their order is part of the adapter's
 * authorization proof. The people of the copy count down from -1. From {@link #FIRST_ADDED} on stand the people whose
 * words a run got beside its copy. They select the copy for an erasure and are no part of the proof.
 */
@Entity
@Table(
        name = "artifact_dependency",
        indexes = {
            @Index(name = "idx_artifact_dependency_person", columnList = "account_id,workspace_id,artifact_id"),
            @Index(name = "idx_artifact_dependency_source", columnList = "workspace_id,source_key,artifact_id")
        })
@IdClass(ArtifactDependency.Key.class)
class ArtifactDependency {
    static final int FIRST_ADDED = 1_000_000;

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
