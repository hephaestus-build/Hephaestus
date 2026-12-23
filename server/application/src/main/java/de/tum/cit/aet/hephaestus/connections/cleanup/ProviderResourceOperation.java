package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Pseudonymous security identity; deliberately has no workspace, person, credential or callback route. */
@Entity
@Table(
        name = "provider_resource_operation",
        uniqueConstraints =
                @UniqueConstraint(name = "uq_provider_resource_operation_identity", columnNames = "identity_hash"))
public class ProviderResourceOperation {
    public enum State {
        REGISTERING,
        PENDING,
        CHECKING,
        DISPATCHING,
        AWAITING_CONFIRMATION,
        NEEDS_AUTHORIZATION,
        CONFIRMATION_REQUIRED
    }

    /**
     * How long a creation can take before discovery looks for its result. A registration can be one of a set of
     * project webhooks, which is adopted only after the last one exists, and discovery removes a webhook that is not adopted.
     */
    static final Duration REGISTRATION_OPEN = Duration.ofMinutes(30);

    @Id
    private UUID id;

    @Column(name = "identity_hash", nullable = false, length = 64, updatable = false)
    private String identityHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 48, updatable = false)
    private IntegrationKind kind;

    @Column(nullable = false, length = 2048, updatable = false)
    private String origin;

    @Enumerated(EnumType.STRING)
    @Column(name = "resource_type", nullable = false, length = 32, updatable = false)
    private ResourceType resourceType;

    @Column(name = "parent_id", nullable = false, length = 256, updatable = false)
    private String parentId;

    @Column(name = "resource_id", nullable = false, length = 256, updatable = false)
    private String resourceId;

    @Column(name = "ownership_hash", length = 96, updatable = false)
    private @Nullable String ownershipHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private State state;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "attempt_epoch", nullable = false)
    private long attemptEpoch;

    @Column(name = "removal_attempts", nullable = false)
    private long removalAttempts;

    @Version
    private long version;

    protected ProviderResourceOperation() {}

    public ProviderResourceOperation(Resource resource, Instant now) {
        this.id = UUID.randomUUID();
        this.identityHash = resource.identity();
        this.kind = resource.kind();
        this.origin = resource.origin();
        this.resourceType = resource.type();
        this.parentId = resource.parentId();
        this.resourceId = resource.resourceId();
        this.ownershipHash = resource.ownershipHash();
        this.state = resource.type() == ResourceType.REGISTRATION ? State.REGISTERING : State.PENDING;
        this.createdAt = now;
        this.updatedAt = now;
        this.nextAttemptAt = resource.type() == ResourceType.REGISTRATION ? now.plus(REGISTRATION_OPEN) : now;
    }

    /**
     * A removal that the connection requested before its resources were captured: an earlier call could already have
     * reached the provider without a durable dispatch permit.
     */
    public static ProviderResourceOperation untrackedRemoval(Resource resource, Instant now) {
        var operation = new ProviderResourceOperation(resource, now);
        operation.removalAttempts = 1;
        operation.state = State.AWAITING_CONFIRMATION;
        return operation;
    }

    public boolean authorizationAvailable(Instant now) {
        if (state != State.NEEDS_AUTHORIZATION) return false;
        nextAttemptAt = now;
        updatedAt = now;
        return true;
    }

    public void transition(State next, Instant now) {
        boolean allowed = state == next
                || switch (state) {
                    case REGISTERING -> next == State.CHECKING || next == State.AWAITING_CONFIRMATION;
                    case CONFIRMATION_REQUIRED -> false;
                    case PENDING, AWAITING_CONFIRMATION, NEEDS_AUTHORIZATION -> next == State.CHECKING;
                    case DISPATCHING ->
                        next == State.CHECKING
                                || next == State.AWAITING_CONFIRMATION
                                || next == State.NEEDS_AUTHORIZATION
                                || next == State.CONFIRMATION_REQUIRED;
                    case CHECKING ->
                        next == State.DISPATCHING
                                // Nothing was asked, so the removal waits for its next turn.
                                || next == State.PENDING
                                || next == State.AWAITING_CONFIRMATION
                                || next == State.NEEDS_AUTHORIZATION
                                || next == State.CONFIRMATION_REQUIRED;
                };
        if (!allowed)
            throw new IllegalStateException("Illegal provider operation transition: " + state + " -> " + next);
        if (next == State.CHECKING) attemptEpoch++;
        if (next == State.DISPATCHING) removalAttempts++;
        state = next;
        updatedAt = now;
        long delay = switch (next) {
            case CHECKING, DISPATCHING -> 600;
            case PENDING, AWAITING_CONFIRMATION, NEEDS_AUTHORIZATION ->
                Math.min(3600L, 60L << Math.min(6L, Math.max(0L, attemptEpoch - 1)));
            default -> 60;
        };
        nextAttemptAt = now.plusSeconds(delay);
    }

    /**
     * Takes back a claim that sent nothing. The removal is due at once, unlike after a fault. The epoch stays, so that
     * claim is over, and {@code removalAttempts} still tells whether an earlier attempt can have reached the provider.
     */
    void withdrawClaim(Instant now) {
        transition(State.PENDING, now);
        nextAttemptAt = now;
    }

    /**
     * Ends an attempt that a limit of the provider stopped. A permit of this attempt goes back, because the provider
     * changed nothing. {@code removalAttempts} still tells whether an earlier attempt can have reached the provider.
     */
    void limited(Instant now) {
        if (state == State.DISPATCHING) removalAttempts--;
        transition(State.AWAITING_CONFIRMATION, now);
    }

    public UUID getId() {
        return id;
    }

    public String getIdentityHash() {
        return identityHash;
    }

    public IntegrationKind getKind() {
        return kind;
    }

    public State getState() {
        return state;
    }

    /**
     * Whether an attempt is over, whatever its result, and none runs now. The epoch alone does not tell, because it also
     * counts a claim that {@link #withdrawClaim} took back. That row is due at once, but a fault delays its next attempt.
     */
    boolean firstAttemptEnded() {
        return switch (state) {
            case REGISTERING, CHECKING, DISPATCHING -> false;
            case PENDING -> nextAttemptAt.isAfter(updatedAt);
            case AWAITING_CONFIRMATION, NEEDS_AUTHORIZATION, CONFIRMATION_REQUIRED -> attemptEpoch > 0;
        };
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getAttemptEpoch() {
        return attemptEpoch;
    }

    public long getRemovalAttempts() {
        return removalAttempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public Resource resource() {
        return new Resource(kind, origin, resourceType, parentId, resourceId, ownershipHash);
    }
}
