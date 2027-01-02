package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One webhook of a {@link ConnectionWebhookRegistration}. It repeats the target, so a set cannot mix targets. */
@Entity
@Table(
        name = "connection_webhook",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_connection_webhook_project",
                        columnNames = {"registration_id", "workspace_id", "target", "project_id", "subscription"}),
        indexes = @Index(name = "idx_connection_webhook_native", columnList = "native_id, target"))
public class ConnectionWebhook {
    @Id
    private UUID id;

    @Column(name = "registration_id", nullable = false, updatable = false)
    private UUID registrationId;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private Target target;

    @Column(name = "project_id", updatable = false)
    private @Nullable Long projectId;

    @Column(updatable = false)
    private @Nullable String subscription;

    @Column(name = "native_id", nullable = false, updatable = false)
    private String nativeId;

    @Column(name = "ownership_hash", updatable = false, length = 64)
    private @Nullable String ownershipHash;

    protected ConnectionWebhook() {}

    ConnectionWebhook(UUID registrationId, long workspaceId, Target target, WebhookSet.Hook hook) {
        this.id = hook.id();
        this.registrationId = registrationId;
        this.workspaceId = workspaceId;
        this.target = target;
        this.projectId = hook.projectId();
        this.subscription = hook.subscription();
        this.nativeId = hook.nativeId();
        this.ownershipHash = hook.ownershipHash();
    }

    public UUID getId() {
        return id;
    }
}
