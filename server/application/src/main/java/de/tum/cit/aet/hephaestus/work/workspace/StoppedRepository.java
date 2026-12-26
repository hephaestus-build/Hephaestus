package de.tum.cit.aet.hephaestus.work.workspace;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * A repository that the workspace stopped. The stop names the provider and the repository's ID there, not a connection
 * or a mirrored repository, so it outlives both. {@link WorkspaceStoppedRepositories} is the only reader and writer.
 */
@Entity
@Table(name = "stopped_repository")
@Getter
@NoArgsConstructor
class StoppedRepository {
    @EmbeddedId
    private Id id;

    /** Null when the removal of the kept work spent it, or when the stop is older than receipts. */
    @Column(name = "receipt")
    private @Nullable UUID receipt;

    /** The primary key has its columns in this order. The workspace is first, so a read by workspace uses its index. */
    @Embeddable
    record Id(
            @Column(name = "workspace_id", nullable = false) Long workspaceId,
            @Column(name = "provider_id", nullable = false) Long providerId,
            @Column(name = "native_id", nullable = false) Long nativeId)
            implements Serializable {}
}
