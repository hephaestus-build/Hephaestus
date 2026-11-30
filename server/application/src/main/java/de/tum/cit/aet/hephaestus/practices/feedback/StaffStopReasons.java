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

    static @Nullable FeedbackStopReason shown(@Nullable FeedbackStopReason stored) {
        return stored != null && NOT_SENT_AGAIN.contains(stored) ? FeedbackStopReason.NOT_SENT_AGAIN : stored;
    }
}
