package de.tum.cit.aet.hephaestus.delivery.action;

import java.util.Arrays;
import java.util.List;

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
     * One product-feedback issue on GitHub, for the instance. GitHub can list the app's issues by their marker, so an
     * attempt whose write may have started reads back before it writes again.
     */
    FILE_ISSUE(false, true, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /**
     * Posts the copies of one feedback on the reviewed work, or reads back copies whose write may have reached the
     * provider. Each copy carries a marker, so an attempt whose write may have started reads back first.
     */
    DELIVER_FEEDBACK(false, false, RestoreTreatment.CHECK, RestoreScopeRule.TARGET),

    /** One answer to a review command. Every attempt checks the command and its reply marker before posting. */
    REVIEW_COMMAND_REPLY(false, false, RestoreTreatment.CHECK, RestoreScopeRule.NOT_NEEDED),

    /** Corrects the posted copies of one feedback in place, to a newer revision. */
    EDIT_FEEDBACK(false, false, RestoreTreatment.REPEAT, RestoreScopeRule.NOT_NEEDED),

    /**
     * Removes or restores the posted copies of one feedback. It wants {@link Wanted#PRESENT}, the change made, because
     * the adapter decides at the attempt which of the two it is.
     */
    RETRACT_FEEDBACK(false, false, RestoreTreatment.REPEAT, RestoreScopeRule.NOT_NEEDED),

    /**
     * Resolves or reopens the provider thread of one posted note, when the problems it cites are no longer present or
     * come back. The thread's state is its readback, so an attempt whose write may have started reads it first.
     */
    RESOLVE_FEEDBACK_THREAD(false, false, RestoreTreatment.CHECK, RestoreScopeRule.NOT_NEEDED),

    /**
     * One Slack message of Hephaestus: the reply to a Slack turn. Each carries its entry in its metadata, so an
     * attempt whose post may have reached Slack reads the history first. The same action takes the reply back when the
     * author of the question deletes it ({@link Wanted#GONE}).
     */
    SLACK_POST(false, false, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /** A durable Slack DM notice, identified in Slack metadata and retried only after proven absence. */
    SLACK_NOTICE(false, false, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /** One immutable, authorized Mentor effect on Slack. A possible write is reconciled in its original location. */
    MENTOR_EFFECT(false, false, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /** Joins a registered public Slack channel; membership provides readback after an unknown outcome. */
    SLACK_JOIN(false, false, RestoreTreatment.CHECK, RestoreScopeRule.NOT_NEEDED),

    /** The consent announcement of one Slack channel setup, confirmed before ingestion starts. */
    SLACK_CONSENT(false, false, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /**
     * Publishes a private product-feedback issue as a new public one, for the instance, on a maintainer's
     * {@code /publish}. The new issue carries a marker, so an attempt whose write may have started looks for it first.
     */
    PUBLISH_REPORT(false, true, RestoreTreatment.CHECK, RestoreScopeRule.SOURCE_TIME),

    /**
     * Scrubs the GitHub issue of an erased product-feedback report, for the instance: moves a public one to the private
     * repository, then replaces its text and closes it. Each step can be read back or repeated safely.
     */
    CLEANUP_ISSUE(false, true, RestoreTreatment.CHECK, RestoreScopeRule.NOT_NEEDED),

    /**
     * Moves a reporter's public product-feedback issue to the private repository, for the instance. The moved issue
     * keeps its marker, so an attempt whose write may have started looks for it there first.
     */
    TRANSFER_ISSUE(false, true, RestoreTreatment.CHECK, RestoreScopeRule.NOT_NEEDED),
    /**
     * Deletes one of Hephaestus's own Slack replies for a person's erasure (#5447). A delete is idempotent: Slack answers
     * {@code message_not_found} for a reply that an earlier attempt deleted, so an attempt deletes again rather than
     * reading back. The reply and its outcome live on the erasure's request, not in the payload.
     */
    SLACK_REPLY_DELETE(false, false, RestoreTreatment.REPEAT, RestoreScopeRule.NOT_NEEDED);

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
     * Whether a complete read proves that an earlier write did not arrive: of a Slack history, or of a channel
     * membership. People can delete a comment, an issue or an answer to a command, so not finding one proves nothing.
     */
    boolean absenceProvable() {
        return this == SLACK_POST || this == MENTOR_EFFECT || this == SLACK_JOIN;
    }

    /**
     * Whether an ended action of this kind can take a new revision. An adapter of another kind does not look for the
     * earlier write first ({@link ActionAttempt#lookFirst()}), so a second revision of it could write twice.
     */
    boolean canBeWantedAgain() {
        return this == SLACK_POST || this == SLACK_NOTICE || this == MENTOR_EFFECT;
    }

    /** What an action of this kind wants, unless its request says otherwise ({@link ActionRequest#removing()}). */
    Wanted wanted() {
        return this == SLACK_REPLY_DELETE || this == CLEANUP_ISSUE ? Wanted.GONE : Wanted.PRESENT;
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
     * check ({@link RestoreBarrierRepository#mark}): Slack answers a second delete that the reply is not there.
     */
    RestoreScopeRule restoreScopeRule(Wanted wanted) {
        return this == SLACK_POST && wanted == Wanted.GONE ? RestoreScopeRule.NOT_NEEDED : restoreScopeRule;
    }

    /** Whether an action of this kind may belong to no workspace, such as an email to an account. */
    public boolean instanceLevel() {
        return instanceLevel;
    }
}
