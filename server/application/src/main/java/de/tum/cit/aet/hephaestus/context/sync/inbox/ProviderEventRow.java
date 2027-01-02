package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One stored provider delivery for one workspace, or for the installation when {@code workspaceId} is null.
 * {@link ProviderEventStore} and {@link InboxArrivals} write through the repository on the database clock.
 * This entity maps the table for the schema check. {@code scope_key} names the workspace and the subject without its
 * event token, with a scope of its own for the events that only remove: at most one event of a scope is leased at a
 * time, and a scope's events are claimed in the order they arrived.
 */
@Entity
@Table(
        name = "provider_event",
        indexes = {
            @Index(name = "idx_provider_event_open_scope", columnList = "scope_key, id"),
            @Index(name = "idx_provider_event_queued", columnList = "available_at, id"),
            @Index(name = "idx_provider_event_handler", columnList = "handler_key, available_at, id"),
            @Index(name = "idx_provider_event_leased_until", columnList = "leased_until"),
            @Index(name = "idx_provider_event_ended", columnList = "ended_at"),
            @Index(name = "idx_provider_event_dead", columnList = "workspace_id, id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProviderEventRow extends OrganizationOwned {

    @Id
    @Column(name = "id", nullable = false)
    private Long id;

    /** Null for an installation event, which arrives before any workspace exists. */
    @Column(name = "workspace_id")
    private @Nullable Long workspaceId;

    /** The recipient at receipt. Installation events and old deliveries may have no recipient. */
    @Column(name = "connection_id")
    private @Nullable Long connectionId;

    @Column(name = "provider", nullable = false, length = 16)
    @Convert(converter = ProviderEventKindConverter.class)
    private IntegrationKind provider;

    @Column(name = "subject", nullable = false, length = 512)
    private String subject;

    /** Null for deliveries stored before handler selection and receipts handled inside the receive transaction. */
    @Column(name = "handler_key", length = 550)
    private @Nullable String handlerKey;

    @Column(name = "scope_key", nullable = false, length = 600)
    private String scopeKey;

    @Column(name = "delivery_key", nullable = false)
    private String deliveryKey;

    @Column(name = "server_id")
    private @Nullable Long serverId;

    @Column(name = "source_server_url", length = 2048)
    private @Nullable String sourceServerUrl;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "sender", columnDefinition = "jsonb")
    private @Nullable JsonNode sender;

    @Column(name = "about", nullable = false, columnDefinition = "text[]")
    private String[] about;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "trace_context", columnDefinition = "jsonb")
    private @Nullable Map<String, String> traceContext;

    /** Empty once the queue handled the event. */
    @Column(name = "payload", nullable = false)
    private byte[] payload;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 8)
    private ProviderEventState state;

    @Column(name = "attempt", nullable = false)
    private int attempt;

    /** Failed attempts whose failure is not known to be operational; they spend the retry budget. */
    @Column(name = "failures", nullable = false)
    private int failures;

    @Column(name = "transient_since")
    private @Nullable Instant transientSince;

    /** The first lock refusal in a series. A provider wait belongs to the retry window but not this wait. */
    @Column(name = "lock_wait_started_at")
    private @Nullable Instant lockWaitStartedAt;

    /** Set while the event waits for a credential that works, because it failed under a refused one. */
    @Column(name = "credential_wait_started_at")
    private @Nullable Instant credentialWaitStartedAt;

    @Column(name = "lease_epoch", nullable = false)
    private int leaseEpoch;

    @Column(name = "available_at", nullable = false)
    private Instant availableAt;

    @Column(name = "leased_until")
    private @Nullable Instant leasedUntil;

    @Column(name = "ended_at")
    private @Nullable Instant endedAt;

    @Column(name = "error_class")
    private @Nullable String errorClass;

    /** Why a message to Hephaestus got no answer. Null if it got one, or if the event is no such message. */
    @Enumerated(EnumType.STRING)
    @Column(name = "unanswered", length = 32)
    private @Nullable Unanswered unanswered;

    @Column(name = "replayed_at")
    private @Nullable Instant replayedAt;

    @Column(name = "replayed_by")
    private @Nullable Long replayedBy;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    @Column(name = "close_reason", length = 16)
    private @Nullable String closeReason;

    @Column(name = "closed_by")
    private @Nullable Long closedBy;
}
