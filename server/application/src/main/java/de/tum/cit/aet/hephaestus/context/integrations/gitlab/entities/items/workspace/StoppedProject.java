package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** A project that the workspace stopped on one connection. The stop outlives the mirror. */
@Entity
@Table(
        schema = "gitlab",
        name = "stopped_project",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_stopped_project",
                        columnNames = {"workspace_id", "connection_id", "server_id", "native_id"}))
@Getter
@NoArgsConstructor
class StoppedProject {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private long workspaceId;
    private @Nullable Long connectionId;
    private long serverId;
    private long nativeId;

    /** An explicit inclusion on this connection overrides an unassigned stop. */
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean included;

    /** Null when the removal of the kept work spent it, or when the stop is older than receipts. */
    @Column(name = "receipt")
    private @Nullable UUID receipt;
}
