package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * What a person asked, at most one per source, or a sealed review that the mentor answers, one per review. An edit of
 * the question raises the version. A question's audience and scope stamp are fixed at admission: a later attempt
 * rechecks the stamp, it never captures a new one.
 */
@Entity
@PersonOwned
@Table(
        name = "mentor_request",
        uniqueConstraints = {
            // One request per source; a source has one account, so the pair is unique where the source is.
            @UniqueConstraint(
                    name = "uk_mentor_request_source",
                    columnNames = {"account_id", "source_id"}),
            @UniqueConstraint(
                    name = "uk_mentor_request_owner",
                    columnNames = {"account_id", "id"}),
            // One request per sealed review event.
            @UniqueConstraint(name = "uk_mentor_request_event", columnNames = "event_id"),
            // A reference names its owner too: the account and owner kind, and a team row's team and workspace.
            @UniqueConstraint(
                    name = "uk_mentor_request_owner_kind",
                    columnNames = {"account_id", "owner_kind", "id"}),
            @UniqueConstraint(
                    name = "uk_mentor_request_team",
                    columnNames = {"team_id", "workspace_id", "id"}),
            @UniqueConstraint(
                    name = "uk_mentor_request_work_place",
                    columnNames = {"work_place_id", "workspace_id", "id"})
        },
        indexes = {
            @Index(name = "idx_mentor_request_source", columnList = "account_id, source_id, owner_kind"),
            @Index(name = "idx_mentor_request_team_source", columnList = "team_id, workspace_id, source_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MentorRequest {
    @Id
    private UUID id;

    /** The requester: the person who asked, also in a team's thread, or a person's review. A team's review has none. */
    private @Nullable Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ColumnDefault("'PERSONAL'")
    private OwnerKind ownerKind;

    /** The owning team, set only for a {@link OwnerKind#TEAM} row. */
    private @Nullable UUID teamId;

    /** The reviewed item that owns the row, set only for a {@link OwnerKind#WORK_PLACE} row. */
    private @Nullable Long workPlaceId;

    /** The team's workspace, which a team's row always names. */
    private @Nullable Long workspaceId;

    /**
     * A message request names its source and route; a review request names its event and review instead. A question in
     * a team's thread also names the review that the thread discusses, so only the kind tells the two apart.
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ColumnDefault("'MESSAGE'")
    private Kind kind;

    private @Nullable UUID sourceId;

    private @Nullable UUID eventId;

    private @Nullable UUID reviewId;

    private int version;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private State state;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable Transport audienceTransport;

    private @Nullable Long audienceConnectionId;

    private @Nullable String audienceContainerId;

    private @Nullable String audienceThreadRoot;

    private @Nullable Long scopeAccountGeneration;

    private @Nullable Long scopeReaderEpoch;

    private @Nullable Long scopeConsentEpoch;

    /** Which {@code AuthorityScope} the stamp holds; the scope columns below are set for it alone. */
    @Column(length = 16)
    private @Nullable String scopeAuthority;

    private @Nullable Long scopeWorkspaceId;

    private @Nullable Long scopeWorkspaceGeneration;

    private @Nullable Long scopeBindingId;

    private @Nullable Long scopeBindingGeneration;

    private @Nullable String scopeNativeActorId;

    @Column(nullable = false)
    private Instant openedAt;

    @Column(nullable = false)
    private Instant deadline;

    /**
     * The question revision and provider-event ref that this version admitted. Only an authorized edit, which raises
     * the version, moves them; an attempt answers this revision, never the source's newest. A request without
     * them answers nothing.
     */
    @Column(length = 64)
    private @Nullable String admittedRevision;

    @Column(length = 64)
    private @Nullable String admittedSourceRef;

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

    /**
     * Raised under the request lock by a Stop, a delete, or an unauthorized edit, whether the request is live or
     * settled. An effect pins it, and its delivery is refused once it moved: a Stop that lost to completion still
     * fences the unsent answer.
     */
    @ColumnDefault("0")
    private long deliveryGeneration;

    /** Why the delivery generation last moved. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private @Nullable DeliveryFence deliveryFence;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable EndReason endReason;

    private @Nullable Instant settledAt;

    /** Whose mentor work the request is, from the row's owner columns, which the owner CHECK keeps whole. */
    public ReviewScope owner() {
        return switch (ownerKind) {
            case PERSONAL ->
                new ReviewScope.Personal(Objects.requireNonNull(accountId, "A personal request names its account"));
            case TEAM ->
                new ReviewScope.Team(
                        Objects.requireNonNull(workspaceId, "A team request names its workspace"),
                        Objects.requireNonNull(teamId, "A team request names its team"));
            case WORK_PLACE -> throw new IllegalStateException("A past review request cannot start a call");
        };
    }

    /** Where intake stamped the question's audience. Only a question has one. */
    public Audience audience() {
        return new Audience(
                Objects.requireNonNull(audienceTransport, "A question names its audience"),
                audienceConnectionId,
                Objects.requireNonNull(audienceContainerId),
                audienceThreadRoot);
    }

    /** The authority that intake stamped on the question, rebuilt for its live recheck. Only a question has one. */
    public ScopeStamp scopeStamp() {
        long account = Objects.requireNonNull(accountId, "A question names its account");
        AuthorityScope authority = switch (Objects.requireNonNull(scopeAuthority, "A question names its authority")) {
            case "PERSONAL" -> new AuthorityScope.Personal();
            case "WORKSPACE" ->
                new AuthorityScope.Workspace(
                        Objects.requireNonNull(scopeWorkspaceId), Objects.requireNonNull(scopeWorkspaceGeneration));
            case "SLACK" ->
                new AuthorityScope.Slack(
                        Objects.requireNonNull(scopeWorkspaceId),
                        Objects.requireNonNull(scopeBindingId),
                        Objects.requireNonNull(scopeBindingGeneration),
                        Objects.requireNonNull(scopeNativeActorId));
            default -> throw new IllegalStateException("Unknown authority " + scopeAuthority);
        };
        return new ScopeStamp(
                account,
                Objects.requireNonNull(scopeAccountGeneration),
                Objects.requireNonNull(scopeReaderEpoch),
                Objects.requireNonNull(scopeConsentEpoch),
                authority);
    }

    public enum DeliveryFence {
        STOPPED,
        SOURCE_DELETED,
        SOURCE_EDITED
    }

    public enum Kind {
        MESSAGE,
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
        TEAM_UNAVAILABLE,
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
        /** A team review whose workspace's team AI rule does not let a model read it. */
        TEAM_AI_NOT_PERMITTED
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
