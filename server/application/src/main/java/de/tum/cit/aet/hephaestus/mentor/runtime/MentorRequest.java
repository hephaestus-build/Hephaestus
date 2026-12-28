package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** The request to answer a sealed board review, one per review. */
@Entity
@Table(
        name = "mentor_request",
        uniqueConstraints = {
            // One request per sealed review event.
            @UniqueConstraint(name = "uk_mentor_request_event", columnNames = "event_id"),
            @UniqueConstraint(
                    name = "uk_mentor_request_board",
                    columnNames = {"board_id", "workspace_id", "id"})
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorRequest {
    @Id
    private UUID id;

    @Column(nullable = false)
    private long boardId;

    @Column(nullable = false)
    private long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Kind kind;

    private @Nullable UUID eventId;

    private @Nullable UUID reviewId;

    private int version;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private State state;

    @Column(nullable = false)
    private Instant openedAt;

    @Column(nullable = false)
    private Instant deadline;

    /** A review request's outcomes, each a code and never text: the work comment, the advice, the contact, the post. */
    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable ReviewOutcome workOutcome;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable ReviewOutcome adviceOutcome;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable ReviewOutcome contactOutcome;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable ReviewOutcome postOutcome;

    /** The step that refused the mentor's answer, only beside the work outcome {@code CHECK_REFUSED}. */
    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable CheckRefusal workRefusal;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable EndReason endReason;

    private @Nullable Instant settledAt;

    public ReviewScope.Board owner() {
        return new ReviewScope.Board(workspaceId, boardId);
    }

    public enum Kind {
        REVIEW
    }

    /** Why a request settled. */
    public enum EndReason {
        STOPPED,
        SOURCE_DELETED,
        DEADLINE_PASSED,
        TIMED_OUT,
        ATTEMPTS_EXHAUSTED,
        AUTHORIZATION_CHANGED,
        BASIS_CHANGED,
        CONSENT_CHANGED,
        TEMPORARY,
        NOT_ADMITTED,
        OWNER_UNAVAILABLE,
        DIGEST_CONFLICT,
        REVIEWED,
        /** The workspace's budget or the call bound refused the model call. */
        LIMIT_REACHED,
        /** The provider refused the model call with a final client error, such as a revoked key. */
        PROVIDER_REFUSED,
        /** The provider did not answer the last call of the last claim, or answered it with a server error or a limit. */
        PROVIDER_UNAVAILABLE,
        /** Another Slack post already answers the question's source (reply coverage), so this request posts none. */
        ALREADY_ANSWERED,
        /** The sealed review failed or was cancelled, so there is nothing final to decide. */
        REVIEW_NOT_COMPLETED,
        /** Board reviews are off in the workspace. */
        BOARD_REVIEWS_OFF
    }

    public enum State implements Lifecycle<State> {
        OPEN,
        RUNNING,
        ANSWERED,
        CONTINUED,
        FAILED,
        STOPPED,
        SUPERSEDED,
        EXPIRED;

        /** Whether the request has ended; an edit of a settled request changes nothing. */
        public boolean settled() {
            return this != OPEN && this != RUNNING;
        }

        @Override
        public boolean canTransitionTo(State next) {
            return switch (this) {
                // A queued attempt that runs out of work time before any claim fails its open request. An open
                // request is answered only by another post that already covers its source: it ends ALREADY_ANSWERED.
                case OPEN -> next != OPEN && next != CONTINUED;
                case RUNNING -> next.settled();
                default -> false;
            };
        }
    }
    /** Reasons recorded by the earlier review writer. */
    enum CheckRefusal {
        /** The gateway does not bind the tool to the place's kind, or the prompt does not offer it. */
        TOOL_NOT_BOUND,
        /** The review's handoff or its sealed job is gone, or the prompt read another handoff. */
        PLACE_GONE,
        /** The arguments are not JSON. */
        NOT_JSON,
        /** The composer's own check refused the draft: its decisions, support, anchors or text. */
        DRAFT_INVALID,
        /** Preparing the draft refused its text. */
        TEXT_REFUSED,
        /** Preparing the draft found that it conflicts with the review's admission. */
        ADMISSION_CONFLICT,
        /** The sealed job's receipt no longer vouches for a copy that preparation read. */
        COPY_UNAVAILABLE,
        /** Another review communicated on the work after the prompt read its public history. */
        PUBLIC_HISTORY_CHANGED,
        /** A write on the work started without a known outcome, so its public history is not known. */
        PUBLIC_DELIVERY_UNRESOLVED
    }
}
