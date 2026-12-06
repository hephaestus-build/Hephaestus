package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import java.util.EnumSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The stop reasons as staff read them (ADR 0125 decision 4). A developer's answer holds later feedback back, so its two
 * reasons read as one with the reasons that hold feedback back without an answer. A narrower group would still say
 * that the developer answered.
 */
final class StaffStopReasons {

    static final Set<FeedbackStopReason> NOT_SENT_AGAIN = Set.copyOf(EnumSet.of(
            FeedbackStopReason.REACTED_DISAGREE,
            FeedbackStopReason.REACTED_NOT_APPLICABLE,
            FeedbackStopReason.NOTHING_NEW,
            FeedbackStopReason.REPEATS_DELIVERED_NOTE,
            FeedbackStopReason.COMPOSER_WITHHELD));

    /** {@link #NOT_SENT_AGAIN} as an SQL list, for the reads that filter and count by the reason that staff read. */
    static final String NOT_SENT_AGAIN_SQL = "'REACTED_DISAGREE','REACTED_NOT_APPLICABLE','NOTHING_NEW',"
            + "'REPEATS_DELIVERED_NOTE','COMPOSER_WITHHELD'";

    private StaffStopReasons() {}

    /** The reasons for which an answer held a copy back. */
    private static final Set<FeedbackStopReason> ANSWERED =
            Set.copyOf(EnumSet.of(FeedbackStopReason.REACTED_DISAGREE, FeedbackStopReason.REACTED_NOT_APPLICABLE));

    /**
     * Whether an answer of the developer held this back. Staff read such feedback as the composer's own withholding of
     * feedback on the work, which has no text and no copy: its reason, {@link FeedbackStopReason#NOT_SENT_AGAIN}, is
     * then all they read. Its text or copies would tell staff that the developer answered (ADR 0164, amendment of
     * 2026-12-05). The row keeps the exact reason.
     */
    static boolean heldForAnswer(@Nullable FeedbackStopReason reason) {
        return reason != null && ANSWERED.contains(reason);
    }

    /**
     * Whether staff read no trace of a copy: one of feedback that an answer held back, or one that an answer held back
     * while its feedback went on. Since #5715 an answer holds back only whole feedback, but a piece stored before that
     * can hold back one note, and a held note beside posted ones would say that the developer answered.
     */
    static boolean hidesCopy(@Nullable FeedbackStopReason feedback, @Nullable FeedbackStopReason copy) {
        return heldForAnswer(feedback) || heldForAnswer(copy);
    }

    static @Nullable FeedbackStopReason shown(@Nullable FeedbackStopReason stored) {
        return stored != null && NOT_SENT_AGAIN.contains(stored) ? FeedbackStopReason.NOT_SENT_AGAIN : stored;
    }
}
