package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * What an action does in the outside world, as the code that carries it out declares it. Each kind has exactly one
 * {@link ActionAdapter}, and the owner of that adapter holds the kind as a constant. The outbox holds no list of kinds:
 * {@link ActionKinds} reads them from the adapters of this build.
 *
 * <p>An action row stores the name, so a name never changes. Two kinds with one name are the same kind. A row whose name
 * no adapter of this build carries stays as it is: it is neither claimed nor ended here, it still holds its lane, and it
 * is read under {@link #unknown}.
 */
public final class ActionKind {
    /** The longest name that the {@code kind} column holds. */
    public static final int MAX_NAME_LENGTH = 32;

    private static final Pattern NAME = Pattern.compile("[A-Z][A-Z0-9_]*");
    private static final Pattern KEY_PREFIX = Pattern.compile("[a-z]+");

    private final String name;
    private final String keyPrefix;
    private final boolean atMostOnce;
    private final RestoreScopeRule restoreScopeRule;
    private final boolean instanceLevel;
    private final Absence absence;
    private final boolean canBeWantedAgain;
    private final boolean removalRepeats;
    private final boolean hasOperation;

    /** What a complete read that finds no effect says about an action whose write may have started. */
    enum Absence {
        /** Nothing: the effect can be gone for another reason, so the action never writes again. */
        PROVES_NOTHING,
        /** That the write never arrived: the action writes again. */
        PROVES_NO_WRITE,
        /**
         * Nothing, because a person can delete the effect. The action can write once more while the tool still accepts
         * the repeated write as the same one ({@link MessageRule}).
         */
        EFFECT_CAN_BE_DELETED
    }

    private ActionKind(
            String name,
            String keyPrefix,
            boolean atMostOnce,
            RestoreScopeRule restoreScopeRule,
            boolean instanceLevel,
            Absence absence,
            boolean canBeWantedAgain,
            boolean removalRepeats,
            boolean hasOperation) {
        if (name.length() > MAX_NAME_LENGTH || !NAME.matcher(name).matches())
            throw new IllegalArgumentException("Not the name of an action kind: " + name);
        if (!KEY_PREFIX.matcher(keyPrefix).matches())
            throw new IllegalArgumentException("Not the key prefix of an action kind: " + keyPrefix);
        this.name = name;
        this.keyPrefix = keyPrefix;
        this.atMostOnce = atMostOnce;
        this.restoreScopeRule = restoreScopeRule;
        this.instanceLevel = instanceLevel;
        this.absence = absence;
        this.canBeWantedAgain = canBeWantedAgain;
        this.removalRepeats = removalRepeats;
        this.hasOperation = hasOperation;
    }

    /**
     * A kind whose provider can be read back. An attempt whose write may have started reads back before it writes
     * again, and a restore check reads the effect ({@link RestoreTreatment#CHECK}).
     *
     * @param name the stored name
     * @param keyPrefix the first part of the delivery key of an action that is keyed by its idempotency key
     * @param restoreScopeRule the restore scope that each new action of the kind supplies
     */
    public static ActionKind readBack(String name, String keyPrefix, RestoreScopeRule restoreScopeRule) {
        return new ActionKind(
                name, keyPrefix, false, restoreScopeRule, false, Absence.PROVES_NOTHING, false, false, false);
    }

    /**
     * A kind whose provider offers no readback. An attempt whose write may have started is never taken again, and a
     * restore ends a live action of the kind without proof ({@link RestoreTreatment#SUPPRESS}).
     */
    public static ActionKind atMostOnce(String name, String keyPrefix) {
        return new ActionKind(
                name, keyPrefix, true, RestoreScopeRule.NOT_NEEDED, false, Absence.PROVES_NOTHING, false, false, false);
    }

    /** The kind of a stored name that no adapter of this build carries. Nothing runs it. */
    static ActionKind unknown(String name) {
        return atMostOnce(name, "unknown");
    }

    /** The kind, for actions that may belong to no workspace, such as an email to an account. */
    public ActionKind forInstance() {
        return new ActionKind(
                name,
                keyPrefix,
                atMostOnce,
                restoreScopeRule,
                true,
                absence,
                canBeWantedAgain,
                removalRepeats,
                hasOperation);
    }

    /** The kind, when a complete read with no match proves that the write never arrived. */
    public ActionKind absenceProvesNoWrite() {
        return withAbsence(Absence.PROVES_NO_WRITE);
    }

    /** The kind, when a person can delete the effect, so that a read with no match does not say what was written. */
    public ActionKind effectCanBeDeleted() {
        return withAbsence(Absence.EFFECT_CAN_BE_DELETED);
    }

    private ActionKind withAbsence(Absence value) {
        if (atMostOnce) throw new IllegalArgumentException(name + " has no readback");
        return new ActionKind(
                name,
                keyPrefix,
                atMostOnce,
                restoreScopeRule,
                instanceLevel,
                value,
                canBeWantedAgain,
                removalRepeats,
                hasOperation);
    }

    /**
     * The kind, when an ended action can take a new revision. Its adapter looks for the earlier write first ({@link
     * ActionAttempt#lookFirst()}). An adapter that does not would write twice.
     */
    public ActionKind wantedAgain() {
        return new ActionKind(
                name,
                keyPrefix,
                atMostOnce,
                restoreScopeRule,
                instanceLevel,
                absence,
                true,
                removalRepeats,
                hasOperation);
    }

    /**
     * The kind, when its removal repeats after a restore without a check: the tool answers a second removal that the
     * effect is not there.
     */
    public ActionKind removalRepeats() {
        return new ActionKind(
                name,
                keyPrefix,
                atMostOnce,
                restoreScopeRule,
                instanceLevel,
                absence,
                canBeWantedAgain,
                true,
                hasOperation);
    }

    /** The kind, when each of its actions names a {@link FeedbackSendAction}. */
    public ActionKind withOperation() {
        return new ActionKind(
                name,
                keyPrefix,
                atMostOnce,
                restoreScopeRule,
                instanceLevel,
                absence,
                canBeWantedAgain,
                removalRepeats,
                true);
    }

    /** The stored name. */
    public String name() {
        return name;
    }

    String keyPrefix() {
        return keyPrefix;
    }

    /**
     * Whether the provider offers no readback. Then an attempt whose write may have started is never taken again.
     */
    public boolean atMostOnce() {
        return atMostOnce;
    }

    Absence absence() {
        return absence;
    }

    /** Whether a complete read with no match proves the same for both kinds. */
    public boolean sameAbsence(ActionKind other) {
        return absence == other.absence;
    }

    boolean canBeWantedAgain() {
        return canBeWantedAgain;
    }

    /** Whether each action of this kind names what it does to the comments on the work. */
    public boolean hasOperation() {
        return hasOperation;
    }

    /** What the restore barrier does with a live action of this kind ({@link RestoreTreatment}). */
    public RestoreTreatment restoreTreatment() {
        return atMostOnce ? RestoreTreatment.SUPPRESS : RestoreTreatment.CHECK;
    }

    /** The restore scope each new action of this kind must supply. */
    public RestoreScopeRule restoreScopeRule() {
        return restoreScopeRule;
    }

    /**
     * The restore scope of an action that wants this. A removal that repeats needs none ({@link #removalRepeats()},
     * {@link RestoreBarrierRepository#mark}). The correction and the removal of a comment on the work repeat too,
     * because they set a comment to a state that the restored rows name.
     */
    RestoreScopeRule restoreScopeRule(Wanted wanted, @Nullable FeedbackSendAction operation) {
        boolean repeats = operation == FeedbackSendAction.RETRACT || (removalRepeats && wanted == Wanted.GONE);
        return repeats ? RestoreScopeRule.NOT_NEEDED : restoreScopeRule;
    }

    /** Whether an action of this kind may belong to no workspace. */
    public boolean instanceLevel() {
        return instanceLevel;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ActionKind kind && kind.name.equals(name);
    }

    @Override
    public int hashCode() {
        return name.hashCode();
    }

    @Override
    public String toString() {
        return name;
    }
}
