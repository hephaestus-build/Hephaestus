package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * One try at answering a request version, leased on the database clock. A claim raises the lease epoch and draws a new
 * token, so the holder of an older claim fails every later check. The work deadline is fixed at creation: no reclaim
 * resets it.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_attempt",
        uniqueConstraints = {
            @UniqueConstraint(name = "uk_mentor_attempt_run", columnNames = "run_id"),
            @UniqueConstraint(
                    name = "uk_mentor_attempt_version",
                    columnNames = {"account_id", "request_id", "request_version"}),
            @UniqueConstraint(
                    name = "uk_mentor_attempt_owner",
                    columnNames = {"account_id", "id"}),
            // A reference names its owner too: the account and owner kind, and a board row's board and workspace. The
            // board's copy of uk_mentor_attempt_version is a partial index of the changelog.
            @UniqueConstraint(
                    name = "uk_mentor_attempt_owner_kind",
                    columnNames = {"account_id", "owner_kind", "id"}),
            @UniqueConstraint(
                    name = "uk_mentor_attempt_board",
                    columnNames = {"board_id", "workspace_id", "id"})
        },
        indexes = {
            @Index(name = "idx_mentor_attempt_due", columnList = "account_id, work_class, state, due_at"),
            @Index(name = "idx_mentor_attempt_request", columnList = "account_id, request_id, owner_kind"),
            @Index(name = "idx_mentor_attempt_board_request", columnList = "board_id, workspace_id, request_id"),
            @Index(name = "idx_mentor_attempt_board_due", columnList = "board_id, work_class, state, due_at"),
            @Index(
                    name = "idx_mentor_attempt_work_place_request",
                    columnList = "work_place_id, workspace_id, request_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorAttempt {
    /**
     * How many claims an attempt gets: a lease that lapses this often ends the attempt. A claim whose call
     * cost nothing, as in most outages, is given back ({@link MentorAttempts#returnClaim}).
     */
    public static final int MAX_CLAIMS = 3;

    /**
     * How long a claim leaves a queued attempt whose input is not final, such as a sealed review whose job still runs,
     * before it looks again: one tick of the review runner. The wait takes no lease and spends no claim.
     */
    public static final Duration INPUT_RECHECK = Duration.ofSeconds(15);

    /** The work budget of a question's attempt; the request's own deadline caps it. */
    public static final Duration INTERACTIVE_BUDGET = Duration.ofMinutes(10);

    /** A duration as the seconds that the attempt queries bind, for their interval arithmetic. */
    static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }

    @Id
    private UUID id;

    /** The request's account, copied at insert. Only a board's or a work place's review attempt has none. */
    private @Nullable Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ColumnDefault("'PERSONAL'")
    private OwnerKind ownerKind;

    /** The owning board, set only for a {@link OwnerKind#BOARD} row. */
    private @Nullable Long boardId;

    /** The reviewed item that owns the row, set only for a {@link OwnerKind#WORK_PLACE} row. */
    private @Nullable Long workPlaceId;

    /** The board's workspace, which a board's row always names. */
    private @Nullable Long workspaceId;

    @Column(nullable = false)
    private UUID requestId;

    private int requestVersion;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private WorkClass workClass;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private State state;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable EndReason endReason;

    /** Attempts with their own lease have no run. */
    private @Nullable UUID runId;

    @ColumnDefault("0")
    private int claims;

    @ColumnDefault("0")
    private long leaseEpoch;

    private @Nullable UUID leaseToken;

    private @Nullable Instant leasedUntil;

    @Column(nullable = false)
    private Instant dueAt;

    @Column(nullable = false)
    private Instant deadline;

    /** The frozen route's payer, model catalog, model and connection, set once when the attempt is prepared. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private AttemptCredential.@Nullable PayerKind routePayer;

    private @Nullable Long routeWorkspaceId;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable ModelCatalog routeModelCatalog;

    private @Nullable Long routeModelId;

    private @Nullable Long routeConnectionId;

    /** A personal route's frozen data-handling tier, price row and limits, so a reclaim rebuilds the same route. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable DataHandlingTier routeTier;

    private @Nullable Long routePriceId;

    private @Nullable Integer routeContextWindowTokens;

    private @Nullable Integer routeMaxOutputTokens;

    /** The provider observation that proved the asker, bound to the lease epoch it was taken for. */
    private @Nullable Long observedEpoch;

    private @Nullable Instant observedAt;

    private @Nullable Long observedReaderEpoch;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(columnDefinition = "text[]")
    private String @Nullable [] observedReaders;

    private @Nullable UUID basisId;

    @Column(nullable = false)
    private Instant createdAt;

    private @Nullable Instant endedAt;

    /** Which capacity an attempt draws on. */
    public enum WorkClass {
        INTERACTIVE,
        CALLBACK,
        BACKGROUND
    }

    public enum State implements Lifecycle<State> {
        QUEUED,
        LEASED,
        ENDED;

        @Override
        public boolean canTransitionTo(State next) {
            return switch (this) {
                case QUEUED -> next != QUEUED;
                case LEASED -> next != QUEUED;
                case ENDED -> false;
            };
        }
    }

    public enum EndReason {
        ANSWERED,
        CONTINUED,
        FENCED,
        VERSION_STALE,
        REQUEST_EXPIRED,
        TIMED_OUT,
        ATTEMPTS_EXHAUSTED,
        AUTHORIZATION_CHANGED,
        BASIS_CHANGED,
        CONSENT_CHANGED,
        TEMPORARY,
        NOT_ADMITTED,
        /** The workspace's budget or the call bound refused the model call. */
        LIMIT_REACHED,
        /** The provider refused the model call with a final client error, such as a revoked key. */
        PROVIDER_REFUSED,
        /** The provider did not answer the last call of the last claim, or answered it with a server error or a limit. */
        PROVIDER_UNAVAILABLE,
        /** Another Slack post already answers the request's source, so the attempt posts nothing. */
        ALREADY_ANSWERED,
        /** The sealed review failed or was cancelled, so there is nothing final to decide. */
        REVIEW_NOT_COMPLETED
    }
}
