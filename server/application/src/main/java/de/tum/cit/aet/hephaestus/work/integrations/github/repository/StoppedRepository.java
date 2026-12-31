package de.tum.cit.aet.hephaestus.work.integrations.github.repository;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * A repository that the workspace stopped on one connection. The stop outlives the mirror. Only an upgrade
 * writes one, and {@link GitHubStoppedRepositories} is the only reader.
 */
@Entity
@Table(schema = "github", name = "stopped_repository")
@Getter
@NoArgsConstructor
class StoppedRepository {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private long workspaceId;
    private @Nullable Long connectionId;
    private long providerId;
    private long nativeId;

    /** An explicit inclusion on this connection overrides an unassigned stop. */
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean included;

    /** Null when the removal of the kept work spent it, or when the stop is older than receipts. */
    @Column(name = "receipt")
    private @Nullable UUID receipt;
}
