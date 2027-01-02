package de.tum.cit.aet.hephaestus.context.connections.connection.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

/**
 * Append-only history of a connection, for people. No transition reads it: a connection's state and its lifecycle
 * generation say what may happen next, and the inbox handles a provider's delivery once.
 */
@Entity
@Table(name = "connection_audit")
public class ConnectionAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private @Nullable Long id;

    /** A foreign key on this and the workspace lets a row name only a connection of that workspace. */
    @Column(name = "connection_id", nullable = false, updatable = false)
    private long connectionId;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "event_type", nullable = false, length = 48)
    private String eventType;

    /** The name of the state at that time. A row outlives a state that a later release removes, so it is no enum. */
    @Column(name = "from_state", length = 32)
    @Nullable
    private String fromState;

    @Column(name = "to_state", length = 32)
    @Nullable
    private String toState;

    @Column(name = "actor_kind", nullable = false, length = 32)
    private String actorKind;

    @Column(name = "actor_ref", length = 256)
    @Nullable
    private String actorRef;

    @Column(name = "actor_account_id")
    @Nullable
    private Long actorAccountId;

    @Column(name = "correlation_id", length = 64)
    @Nullable
    private String correlationId;

    @Column(name = "detail", columnDefinition = "text")
    @Nullable
    private String detail;

    @CreationTimestamp
    @Column(name = "occurred_at", nullable = false, updatable = false)
    private @Nullable Instant occurredAt;

    protected ConnectionAudit() {}

    public ConnectionAudit(
            long workspaceId,
            long connectionId,
            String eventType,
            @Nullable String fromState,
            @Nullable String toState,
            String actorKind,
            @Nullable String actorRef,
            @Nullable String correlationId,
            @Nullable String detail) {
        this.workspaceId = workspaceId;
        this.connectionId = connectionId;
        this.eventType = eventType;
        this.fromState = fromState;
        this.toState = toState;
        this.actorKind = actorKind;
        this.actorRef = actorRef;
        this.correlationId = correlationId;
        this.detail = detail;
    }

    public void setActorAccountId(@Nullable Long accountId) {
        this.actorAccountId = accountId;
    }

    public @Nullable Long getActorAccountId() {
        return actorAccountId;
    }

    public @Nullable Long getId() {
        return id;
    }

    public long getConnectionId() {
        return connectionId;
    }

    public String getEventType() {
        return eventType;
    }

    @Nullable
    public String getFromState() {
        return fromState;
    }

    @Nullable
    public String getToState() {
        return toState;
    }

    public String getActorKind() {
        return actorKind;
    }

    @Nullable
    public String getActorRef() {
        return actorRef;
    }

    @Nullable
    public String getCorrelationId() {
        return correlationId;
    }

    @Nullable
    public String getDetail() {
        return detail;
    }

    public Instant getOccurredAt() {
        return Objects.requireNonNull(occurredAt, "Connection audit has not been persisted");
    }
}
