package de.tum.cit.aet.hephaestus.connections.connection.audit;

import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "connection_id", nullable = false)
    private Connection connection;

    /** The workspace of {@link #connection}; a foreign key on both columns keeps them equal. */
    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "event_type", nullable = false, length = 48)
    private String eventType;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_state", length = 32)
    @Nullable
    private ConnectionState fromState;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_state", length = 32)
    @Nullable
    private ConnectionState toState;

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
            Connection connection,
            String eventType,
            @Nullable ConnectionState fromState,
            @Nullable ConnectionState toState,
            String actorKind,
            @Nullable String actorRef,
            @Nullable String correlationId,
            @Nullable String detail) {
        this.connection = connection;
        this.workspaceId = connection.getWorkspaceId();
        this.eventType = eventType;
        this.fromState = fromState;
        this.toState = toState;
        this.actorKind = actorKind;
        this.actorRef = actorRef;
        this.correlationId = correlationId;
        this.detail = detail;
    }

    public static ConnectionAudit of(
            Connection connection,
            @Nullable ConnectionState fromState,
            ConnectionState toState,
            ConnectionLifecycle.Cause cause) {
        var entry = new ConnectionAudit(
                connection,
                cause.eventType(),
                fromState,
                toState,
                cause.actorKind(),
                cause.actorRef(),
                cause.correlationId(),
                cause.detail());
        entry.setActorAccountId(cause.actorAccountId());
        return entry;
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

    public Connection getConnection() {
        return connection;
    }

    public String getEventType() {
        return eventType;
    }

    @Nullable
    public ConnectionState getFromState() {
        return fromState;
    }

    @Nullable
    public ConnectionState getToState() {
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
