package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * The membership reasons for which Hephaestus withholds a practice on purpose, by a policy decision, not a failure.
 * Selection writes the role, bot, scope and checks reasons. Capture writes the readiness and fit reasons. Practice
 * start writes {@code REPLACED} when a newer review of the item measured the practice or can still measure it,
 * {@code SOURCES_MOVED} when its own sources moved and none does, and {@code READINESS_REFUSED} when they cannot be
 * verified. A replaced review writes {@code REPLACED}, or {@code SOURCES_MOVED} for a practice in feedback mode Off
 * that the newer push leaves out. A claim writes {@code REPLACED} for each practice of a queued event review that a
 * newer review takes over whole, and {@code OUTSIDE_REVIEW_SCOPE} when the review scope no longer covers any of them. An
 * attempt that ended writes {@code NOT_RUN} for each practice it never measured.
 * Staging and admission write {@code ROLE_UNAVAILABLE} when the developer is no longer eligible,
 * {@code WORKSPACE_INACTIVE} when the workspace is not active, and {@code OUTSIDE_REVIEW_SCOPE} when the review scope no
 * longer covers the work or the developer. Only history holds {@code STALE_ROLLOUT_REVISION}: a review setting changed
 * while the review waited or ran, whether or not it was about the review. A team review that no team AI rule lets a model read writes
 * {@code TEAM_AI_NOT_PERMITTED}. A seal after a submitted version ended writes {@code VERSION_UNAVAILABLE} for each
 * open or staged assignment, and the cleanup of that version for each that is still staged. Capture writes
 * {@code CONSENT_WITHHELD} for each open practice when a person whose work the capture reads has not allowed it, and
 * {@code PRACTICE_STOPPED} for a practice that an admin stopped after the review was asked for. Selection writes
 * {@code MODEL_PURPOSE_UNKNOWN}.
 *
 * <p>Every other membership reason is a failure of a run or of admission: a {@link ReviewStopReason} of an attempt
 * that failed or stopped, a candidate refusal, {@code COPY_AUTHORITY_UNAVAILABLE}, or a reason that only history
 * from before 1.0 holds.
 */
public final class ReviewWithholdings {

    public static final String ROLE_UNAVAILABLE = "ROLE_UNAVAILABLE";
    public static final String ROLE_AMBIGUOUS = "ROLE_AMBIGUOUS";
    public static final String BOT_AUTHOR = "BOT_AUTHOR";
    public static final String BOT_REVIEWER = "BOT_REVIEWER";
    public static final String OUTSIDE_REVIEW_SCOPE = "OUTSIDE_REVIEW_SCOPE";
    public static final String CHECKS_PENDING = "CHECKS_PENDING";
    public static final String CHECKS_AWAITING_APPROVAL = "CHECKS_AWAITING_APPROVAL";
    public static final String NO_CHECKS_REPORTED = "NO_CHECKS_REPORTED";
    public static final String WORKSPACE_INACTIVE = "WORKSPACE_INACTIVE";
    public static final String STALE_ROLLOUT_REVISION = ReviewStopReason.STALE_ROLLOUT_REVISION.name();
    /** The submitted version that the assignment reads was withdrawn, erased or expired, or its item removed. */
    public static final String VERSION_UNAVAILABLE = "VERSION_UNAVAILABLE";

    /** Admission could not confirm the custody of the copy that a result would cite. It is a failure, not a policy. */
    public static final String COPY_AUTHORITY_UNAVAILABLE = "COPY_AUTHORITY_UNAVAILABLE";

    /**
     * Capture could not read the work, because a person whose work it reads has not allowed it: an AI choice of No AI,
     * a suppression or an inactive account. It names no person and says nothing about the work or its evidence. It is
     * deliberate, and nothing carries it: a later event reviews the practice again.
     */
    public static final String CONSENT_WITHHELD = "CONSENT_WITHHELD";

    /**
     * An admin stopped the practice after the review was asked for and before it started. Nothing carries it, so a
     * resume replays no review: a later event or request reviews the practice again.
     */
    public static final String PRACTICE_STOPPED = "PRACTICE_STOPPED";

    /**
     * The practice names a model purpose that this server does not know. Nothing carries it: only a new version of the
     * practice, or of Hephaestus, changes it.
     */
    public static final String MODEL_PURPOSE_UNKNOWN = "MODEL_PURPOSE_UNKNOWN";

    /** A pinned practice whose reads the current source catalog cannot capture for the reviewed item. */
    public static final String SOURCE_CONTRACT_UNSUPPORTED = "source_contract_unsupported";

    /** A pinned item practice that declares a review event or About role that its item kind does not offer. */
    public static final String ITEM_CAPABILITY_UNSUPPORTED = "item_capability_unsupported";

    /**
     * Reasons of a practice that was never measured and is still owed: it waits for the item's checks, a newer
     * occasion replaced its review, its own sources moved, it was not ready, it never ran, or the work's evidence was
     * too large to capture or read. Not ready covers sources that could not be verified at practice start or seal and too
     * little captured evidence. None of them says that the practice does not apply. The item's next readiness edge
     * selects it again, whatever that edge's occasions select. The one exception: occasions that all continue leave out a
     * practice in feedback mode Off that reviews at a milestone, unless its own version still owes it.
     */
    public static final List<String> CARRIED = List.of(
            CHECKS_PENDING,
            NO_CHECKS_REPORTED,
            CHECKS_AWAITING_APPROVAL,
            ReviewStopReason.REPLACED.name(),
            ReviewStopReason.SOURCES_MOVED.name(),
            ReviewStopReason.READINESS_REFUSED.name(),
            ReviewStopReason.NOT_RUN.name(),
            ReviewStopReason.EVIDENCE_TOO_LARGE.name());

    /**
     * Carried reasons that ask for a follow-up occasion at the same version, as no newer event may come: the sources
     * moved, the practice never ran, or a newer review took it over and then ended without measuring it.
     */
    public static final Set<String> FOLLOW_UP = Set.of(
            ReviewStopReason.SOURCES_MOVED.name(), ReviewStopReason.NOT_RUN.name(), ReviewStopReason.REPLACED.name());

    /**
     * The reason a practice that the run left unmeasured keeps: a run that ran out of time, ended early or lost its
     * access leaves it owed ({@code NOT_RUN}), and any other stop keeps its own reason.
     */
    public static ReviewStopReason unmeasured(ReviewStopReason stop) {
        return switch (stop) {
            case DEADLINE, TIMED_OUT, EXECUTION_INCOMPLETE, AUTHORITY_CHANGED, PRACTICES_DISABLED ->
                ReviewStopReason.NOT_RUN;
            default -> stop;
        };
    }

    /**
     * Every reason for which Hephaestus withholds a practice on purpose, by a policy decision, not a failure. A practice
     * that never ran ({@code NOT_RUN}) is carried, but its review's execution did not finish.
     */
    public static final Set<String> DELIBERATE = Set.copyOf(Stream.concat(
                    CARRIED.stream().filter(reason -> !reason.equals(ReviewStopReason.NOT_RUN.name())),
                    Stream.of(
                            ROLE_UNAVAILABLE,
                            ROLE_AMBIGUOUS,
                            BOT_AUTHOR,
                            BOT_REVIEWER,
                            OUTSIDE_REVIEW_SCOPE,
                            WORKSPACE_INACTIVE,
                            STALE_ROLLOUT_REVISION,
                            SOURCE_CONTRACT_UNSUPPORTED,
                            ITEM_CAPABILITY_UNSUPPORTED,
                            CONSENT_WITHHELD,
                            PRACTICE_STOPPED,
                            MODEL_PURPOSE_UNKNOWN,
                            ReviewStopReason.TEAM_AI_NOT_PERMITTED.name(),
                            ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE.name(),
                            VERSION_UNAVAILABLE))
            .toList());

    /**
     * The reasons for which a review that took over a practice from an older {@code REPLACED} review owes it nothing
     * when it withholds it: every deliberate reason, an erasure, and an administrator's cancellation. An erased person
     * gets no new rows, so no follow-up occasion is asked for them. Any other reason is a failure of that review, and the
     * practice stays owed.
     */
    public static final Set<String> NOT_OWED_AFTER_HANDOVER = Set.copyOf(Stream.concat(
                    DELIBERATE.stream(),
                    Stream.of(ReviewStopReason.PERSON_DATA_ERASED.name(), ReviewStopReason.CANCELLED_BY_ADMIN.name()))
            .toList());

    /**
     * The reason as staff read it. What a person set for themselves is private (ADR 0125 decision 1), so a consent that is
     * not in place reads as a role that no eligible person holds.
     */
    public static @Nullable String shownToStaff(@Nullable String stored) {
        return CONSENT_WITHHELD.equals(stored) ? ROLE_UNAVAILABLE : stored;
    }

    /**
     * The reason as staff read it on a review with this audience. Staff do not read the observations of a personal
     * review (ADR 0125). A candidate refusal can name the outcome that the review tried to record, so there it says only
     * that the result was withheld.
     */
    public static @Nullable String shownToStaff(ReviewAudience audience, @Nullable String stored) {
        return audience == ReviewAudience.PERSONAL && CandidateRefusal.isWireValue(stored)
                ? ReviewStopReason.RESULT_WITHHELD.name()
                : shownToStaff(stored);
    }

    private ReviewWithholdings() {}
}
