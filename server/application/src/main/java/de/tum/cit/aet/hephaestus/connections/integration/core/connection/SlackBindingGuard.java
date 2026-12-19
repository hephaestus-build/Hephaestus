package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * The authority of one Slack connection: its exact team, whether it is active, and a generation. Only the database
 * writes it, in the connection's own write ({@code slack_binding_guard_follows_connection}), so the application maps
 * it read-only. It holds no credential, message or person.
 */
@Entity
@Immutable
@Table(name = "slack_binding_guard")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SlackBindingGuard {

    @Id
    @Column(name = "connection_id")
    private long connectionId;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "team_id", length = 64)
    private @Nullable String teamId;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false)
    @ColumnDefault("1")
    private long generation;
}
