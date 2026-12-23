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
 * newer review takes over whole, and {@code STALE_ROLLOUT_REVISION} when the review settings changed while it waited. An attempt that ended writes {@code NOT_RUN} for each practice it never measured.
 * Staging and admission write {@code ROLE_UNAVAILABLE} when the developer is no longer eligible,
 * {@code WORKSPACE_INACTIVE} when the workspace is not active, and {@code STALE_ROLLOUT_REVISION} when the workspace's
 * review settings changed while the review waited. A team review that no team AI rule lets a model read writes
 * {@code TEAM_AI_NOT_PERMITTED}. A seal after a submitted version ended writes {@code VERSION_UNAVAILABLE} for each
 * open or staged assignment, and the cleanup of that version for each that is still staged. Capture writes
 * {@code CONSENT_WITHHELD} for each open practice when a person whose work the capture reads has not allowed it.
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
            case DEADLINE, TIMED_OUT, EXECUTION_INCOMPLETE, AUTHORITY_CHANGED -> ReviewStopReason.NOT_RUN;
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
                            ReviewStopReason.TEAM_AI_NOT_PERMITTED.name(),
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
     * The reasons that staff read on a personal review as they are stored. Each says nothing about a person's own data
     * or choice, nor about what the review tried to record. A reason that is not here reads as
     * {@link ReviewStopReason#RESULT_WITHHELD}, so a new reason stays private until somebody adds it. Two reasons that
     * describe the run are not here: the runner also stops an attempt to record Met as {@code EVIDENCE_TOO_LARGE}, so
     * that one reads as a run that failed, and {@code COPY_AUTHORITY_UNAVAILABLE} can follow the erasure of a person.
     */
    private static final Set<String> SHOWN_ON_A_PERSONAL_REVIEW = Set.copyOf(Stream.concat(
                    Stream.of(
                            ROLE_UNAVAILABLE,
                            ROLE_AMBIGUOUS,
                            BOT_AUTHOR,
                            BOT_REVIEWER,
                            OUTSIDE_REVIEW_SCOPE,
                            CHECKS_PENDING,
                            CHECKS_AWAITING_APPROVAL,
                            NO_CHECKS_REPORTED,
                            WORKSPACE_INACTIVE,
                            VERSION_UNAVAILABLE,
                            SOURCE_CONTRACT_UNSUPPORTED,
                            ITEM_CAPABILITY_UNSUPPORTED),
                    Stream.of(
                                    ReviewStopReason.TIMED_OUT,
                                    ReviewStopReason.EXECUTION_FAILED,
                                    ReviewStopReason.PREPARATION_FAILED,
                                    ReviewStopReason.PROCESSING_FAILED,
                                    ReviewStopReason.STALE_ROLLOUT_REVISION,
                                    ReviewStopReason.CANCELLED_BY_ADMIN,
                                    ReviewStopReason.REPLACED,
                                    ReviewStopReason.EXECUTION_INCOMPLETE,
                                    ReviewStopReason.RESULT_WITHHELD,
                                    ReviewStopReason.READINESS_REFUSED,
                                    ReviewStopReason.SUSPECT_LISTING,
                                    ReviewStopReason.BUDGET,
                                    ReviewStopReason.USAGE_UNVERIFIABLE,
                                    ReviewStopReason.DEADLINE,
                                    ReviewStopReason.CANCELLED,
                                    ReviewStopReason.ENUMERATION_FAILED,
                                    ReviewStopReason.ENUMERATION_LIMIT,
                                    ReviewStopReason.NO_SCAN_PRACTICES,
                                    ReviewStopReason.MODEL_CHANGED,
                                    ReviewStopReason.MODEL_UNAVAILABLE,
                                    ReviewStopReason.ERROR,
                                    ReviewStopReason.CONTRACT_CHANGED,
                                    ReviewStopReason.NO_SANDBOX_ROOM,
                                    ReviewStopReason.COMPOSITION_UNCONFIRMED,
                                    ReviewStopReason.PROVIDER_UNAVAILABLE,
                                    ReviewStopReason.SOURCES_MOVED,
                                    ReviewStopReason.NOT_RUN,
                                    ReviewStopReason.AUTHORITY_CHANGED,
                                    ReviewStopReason.TEAM_AI_NOT_PERMITTED,
                                    ReviewStopReason.PERSON_ATTRIBUTION_UNKNOWN)
                            .map(Enum::name))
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
     * review (ADR 0125), so they do not read there why one was withheld either: a refusal can say which outcome the
     * review tried to record. {@code EVIDENCE_TOO_LARGE} reads as {@code EXECUTION_FAILED}, which the runner's other
     * stops about a candidate are stored as. {@code RESULT_WITHHELD} beside a failed script would still tell it apart.
     */
    public static @Nullable String shownToStaff(ReviewAudience audience, @Nullable String stored) {
        if (audience != ReviewAudience.PERSONAL) return shownToStaff(stored);
        return ReviewStopReason.EVIDENCE_TOO_LARGE.name().equals(stored)
                ? ReviewStopReason.EXECUTION_FAILED.name()
                : shownOnAPersonalReview(stored, ReviewStopReason.RESULT_WITHHELD.name());
    }

    /** The reason as staff read it on a personal review, with {@code hidden} for one that they do not read there. */
    public static @Nullable String shownOnAPersonalReview(@Nullable String stored, String hidden) {
        var shown = shownToStaff(stored);
        return shown == null || SHOWN_ON_A_PERSONAL_REVIEW.contains(shown) ? shown : hidden;
    }

    /**
     * Why a review stopped, as staff read it: a personal review keeps only the reasons that staff read there. One that
     * stopped as {@code EVIDENCE_TOO_LARGE} reads as {@code EXECUTION_INCOMPLETE}, as a review does whose practices the
     * runner stopped for another reason about a candidate.
     */
    public static @Nullable ReviewStopReason stopShownToStaff(
            ReviewAudience audience, @Nullable ReviewStopReason stored) {
        if (stored == null || audience != ReviewAudience.PERSONAL) return stored;
        if (stored == ReviewStopReason.EVIDENCE_TOO_LARGE) return ReviewStopReason.EXECUTION_INCOMPLETE;
        return SHOWN_ON_A_PERSONAL_REVIEW.contains(stored.name()) ? stored : null;
    }

    /**
     * The script stops that staff read on a personal review. Each is about the run. Any other stop is about the
     * candidate or an answer, and {@code TOO_LARGE} can be an attempt to record Met.
     */
    private static final Set<ScriptStopReason> SCRIPT_STOPS_SHOWN_ON_A_PERSONAL_REVIEW = Set.of(
            ScriptStopReason.UNAVAILABLE,
            ScriptStopReason.BUDGET,
            ScriptStopReason.DEADLINE,
            ScriptStopReason.REFUSED,
            ScriptStopReason.ERROR,
            ScriptStopReason.CANCELLED,
            ScriptStopReason.INVALID_SCRIPT);

    /**
     * A script run as staff read it. On a personal review it has no error text, because a script writes that text and
     * the runner puts candidate refusals into it, and no cause of a candidate that was refused.
     */
    public static PracticeScriptRunDTO scriptShownToStaff(ReviewAudience audience, PracticeScriptRunDTO run) {
        if (audience != ReviewAudience.PERSONAL) return run;
        var stop = run.stopReason();
        return new PracticeScriptRunDTO(
                run.jobId(),
                run.attempt(),
                run.practiceId(),
                run.practiceVersionId(),
                run.status(),
                run.scriptKind(),
                stop != null && SCRIPT_STOPS_SHOWN_ON_A_PERSONAL_REVIEW.contains(stop) ? stop : null,
                null,
                run.finishedAt(),
                run.durationMs(),
                null,
                true,
                run.reviewModelCalls());
    }

    private ReviewWithholdings() {}
}
