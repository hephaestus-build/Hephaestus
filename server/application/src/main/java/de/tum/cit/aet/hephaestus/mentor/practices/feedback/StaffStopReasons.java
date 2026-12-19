package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.util.EnumSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The stop reasons as staff read them (ADR 0125 decision 1). What a person answered or set for themselves is private, so
 * those reasons read as one with reasons that no person caused. A narrower group would still say that the person
 * answered or changed a setting.
 */
final class StaffStopReasons {

    static final Set<FeedbackStopReason> NOT_SENT_AGAIN = Set.copyOf(EnumSet.of(
            FeedbackStopReason.REACTED_DISAGREE,
            FeedbackStopReason.REACTED_NOT_APPLICABLE,
            FeedbackStopReason.NOTHING_NEW,
            FeedbackStopReason.REPEATS_DELIVERED_NOTE,
            FeedbackStopReason.COMPOSER_WITHHELD,
            FeedbackStopReason.NO_AI,
            FeedbackStopReason.DELIVERY_OFF,
            FeedbackStopReason.PERSON_SUPPRESSED,
            FeedbackStopReason.RECIPIENT_UNAVAILABLE,
            FeedbackStopReason.CONSENT_WITHHELD));

    /** {@link #NOT_SENT_AGAIN} as an SQL list, for the reads that filter and count by the reason that staff read. */
    static final String NOT_SENT_AGAIN_SQL = "'REACTED_DISAGREE','REACTED_NOT_APPLICABLE','NOTHING_NEW',"
            + "'REPEATS_DELIVERED_NOTE','COMPOSER_WITHHELD','NO_AI','DELIVERY_OFF','PERSON_SUPPRESSED',"
            + "'RECIPIENT_UNAVAILABLE','CONSENT_WITHHELD'";

    private StaffStopReasons() {}

    /** Whether staff read that feedback was not sent, and not why. */
    static boolean folded(@Nullable FeedbackStopReason stored) {
        return stored != null && NOT_SENT_AGAIN.contains(stored);
    }

    /**
     * Staff cannot infer a private answer from a missing note beside posted ones. Apply the same rule to every
     * reason shown as NOT_SENT_AGAIN. A quiet conversation retains its chat turn, as a quiet composition does.
     */
    static boolean hidesCopy(
            FeedbackDestination destination, @Nullable FeedbackStopReason feedback, @Nullable FeedbackStopReason copy) {
        if (folded(feedback)) return destination == FeedbackDestination.ON_WORK;
        return folded(copy);
    }

    static @Nullable FeedbackStopReason shown(@Nullable FeedbackStopReason stored) {
        return folded(stored) ? FeedbackStopReason.NOT_SENT_AGAIN : stored;
    }
}
