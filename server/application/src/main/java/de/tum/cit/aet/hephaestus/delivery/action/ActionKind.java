package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What an action does in the outside world. The database CHECK lists the same names, and each kind has exactly one
 * {@link ActionAdapter}. A build selects only what its adapters declare ({@link ActionAdapter#variants()}): a row that a
 * newer build wrote under another kind or variant stays as it is, and still holds its lane.
 */
public enum ActionKind {
    /**
     * One email through the SMTP relay. Email has no readback, so it is sent at most once: an attempt whose write may
     * have started ends {@link ActionState#UNCERTAIN} and is never sent again. It may belong to no workspace.
     */
    EMAIL(true, true, RestoreTreatment.SUPPRESS, RestoreScopeRule.NOT_NEEDED),

    /**
     * One GitHub issue of a product-feedback report, for the instance, from its first write to its removal: file it,
     * publish it as a new public issue, move it to the private repository, or scrub it ({@link Wanted#GONE}). Its marker
     * or its number finds it, so an attempt whose write may have started looks before it writes. {@link IssueActions}
     * reads and removes these actions.
     */
    FILE_ISSUE(false, true, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /**
     * The comments of one feedback on the reviewed work. {@link FeedbackSendAction} says what the action does: post
     * them, read back comments whose write may have reached the provider, correct them in place, or remove and restore
     * them. Each comment carries a marker, so an attempt whose write may have started reads back first. A removal wants
     * {@link Wanted#PRESENT}, the change made, because the adapter decides at the attempt which of the two it is.
     */
    WORK_COMMENT(false, false, RestoreTreatment.CHECK, RestoreScopeRule.TARGET),

    /** One answer to a review command. Every attempt checks the command and its reply marker before posting. */
    REVIEW_COMMAND_REPLY(false, false, RestoreTreatment.CHECK, RestoreScopeRule.NOT_NEEDED),

    /**
     * Resolves or reopens the provider thread of one posted note, when the problems it cites are no longer present or
     * come back. The thread's state is its readback, so an attempt whose write may have started reads it first.
     */
    RESOLVE_FEEDBACK_THREAD(false, false, RestoreTreatment.CHECK, RestoreScopeRule.NOT_NEEDED),

    /**
     * One Slack message of Hephaestus: the reply to a Slack turn. Each carries its key in its metadata, so an
     * attempt whose post may have reached Slack reads the history first. The same action takes the reply back when the
     * author of the question deletes it, or when a person's erasure does ({@link Wanted#GONE}).
     */
    SLACK_POST(false, false, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /** A durable Slack DM notice. An empty history cannot authorize another post after an unknown write. */
    SLACK_NOTICE(false, false, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /** One immutable, authorized Mentor effect on Slack. A possible write is reconciled in its original location. */
    MENTOR_EFFECT(false, false, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /** Joins a registered public Slack channel; membership provides readback after an unknown outcome. */
    SLACK_JOIN(false, false, RestoreTreatment.CHECK, RestoreScopeRule.NOT_NEEDED),

    /** The consent announcement of one Slack channel setup, confirmed before ingestion starts. */
    SLACK_CONSENT(false, false, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME);

    private static final List<String> NAMES =
            Arrays.stream(values()).map(ActionKind::name).toList();

    private final boolean atMostOnce;
    private final boolean instanceLevel;
    private final RestoreTreatment restoreTreatment;
    private final RestoreScopeRule restoreScopeRule;

    ActionKind(
            boolean atMostOnce,
            boolean instanceLevel,
            RestoreTreatment restoreTreatment,
            RestoreScopeRule restoreScopeRule) {
        if (restoreScopeRule == null
                || (restoreTreatment != RestoreTreatment.CHECK && restoreScopeRule != RestoreScopeRule.NOT_NEEDED))
            throw new IllegalArgumentException("Only a checked kind can require a restore scope");
        if (atMostOnce != (restoreTreatment == RestoreTreatment.SUPPRESS))
            throw new IllegalArgumentException("Only an at-most-once kind is suppressed after a restore");
        this.atMostOnce = atMostOnce;
        this.instanceLevel = instanceLevel;
        this.restoreTreatment = restoreTreatment;
        this.restoreScopeRule = restoreScopeRule;
    }

    /** The names of every kind of this build: the kinds that the retention sweep takes, as an ended row has no payload. */
    static List<String> names() {
        return NAMES;
    }

    /**
     * Whether the provider offers no readback. Then an attempt whose write may have started is never taken again; the
     * database refuses it for these kinds.
     */
    public boolean atMostOnce() {
        return atMostOnce;
    }

    /**
     * Whether the rule treats a complete read with no match as proof of absence. A Slack answer has a separate
     * rule because a person can delete the first post.
     */
    boolean absenceProvable() {
        return this == MENTOR_EFFECT || this == SLACK_JOIN;
    }

    /**
     * Whether an ended action of this kind can take a new revision. An adapter of another kind does not look for the
     * earlier write first ({@link ActionAttempt#lookFirst()}), so a second revision of it could write twice.
     */
    boolean canBeWantedAgain() {
        return this == SLACK_POST || this == SLACK_NOTICE || this == MENTOR_EFFECT || this == FILE_ISSUE;
    }

    /** What the restore barrier does with a live action of this kind ({@link RestoreTreatment}). */
    public RestoreTreatment restoreTreatment() {
        return restoreTreatment;
    }

    /** The restore scope each new action of this kind must supply. */
    public RestoreScopeRule restoreScopeRule() {
        return restoreScopeRule;
    }

    /**
     * The restore scope of an action that wants this. The removal of a Slack reply repeats after a restore without a
     * check ({@link RestoreBarrierRepository#mark}): Slack answers a second delete that the reply is not there. The
     * correction and the removal of a comment on the work repeat too, because they set a comment to a state that the
     * restored rows name. The removal of a report's issue has no report left to take the time from, and each of its
     * steps can repeat. Its restore check still looks whether the marker is there.
     */
    RestoreScopeRule restoreScopeRule(Wanted wanted, @Nullable FeedbackSendAction operation) {
        boolean repeats = operation == FeedbackSendAction.EDIT
                || operation == FeedbackSendAction.RETRACT
                || ((this == SLACK_POST || this == FILE_ISSUE) && wanted == Wanted.GONE);
        return repeats ? RestoreScopeRule.NOT_NEEDED : restoreScopeRule;
    }

    /** Whether an action of this kind may belong to no workspace, such as an email to an account. */
    public boolean instanceLevel() {
        return instanceLevel;
    }
}
