package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The one registration whose webhooks a connection holds. A replacement is a new row with a new id, so a credential that
 * names an earlier registration proves nothing.
 */
@Entity
@Table(
        name = "connection_webhook_registration",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_connection_webhook_registration_connection",
                    columnNames = {"connection_id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uq_connection_webhook_registration_target",
                    columnNames = {"id", "workspace_id", "target"})
        })
public class ConnectionWebhookRegistration {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "connection_id", nullable = false, updatable = false)
    private long connectionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private Target target;

    /** The route of a subscription, from which its URL and signing secret derive. */
    @Column(updatable = false)
    private @Nullable String route;

    protected ConnectionWebhookRegistration() {}

    ConnectionWebhookRegistration(UUID id, long workspaceId, long connectionId, Target target, @Nullable String route) {
        this.id = id;
        this.workspaceId = workspaceId;
        this.connectionId = connectionId;
        this.target = target;
        this.route = route;
    }

    public UUID getId() {
        return id;
    }
}
