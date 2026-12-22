package de.tum.cit.aet.hephaestus.workspaces;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.util.UUID;
import lombok.EqualsAndHashCode;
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

    @Embeddable
    @Getter
    @NoArgsConstructor
    @EqualsAndHashCode
    static class Id implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        @Column(name = "workspace_id", nullable = false)
        private Long workspaceId;

        @Column(name = "provider_id", nullable = false)
        private Long providerId;

        @Column(name = "native_id", nullable = false)
        private Long nativeId;
    }
}
