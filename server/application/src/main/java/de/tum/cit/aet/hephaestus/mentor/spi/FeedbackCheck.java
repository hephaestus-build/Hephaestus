package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record FeedbackCheck(
        FeedbackCheckStage stage,
        boolean allowed,
        @Nullable FeedbackStopReason reason,
        Instant checkedAt,
        FeedbackCheckFacts facts) {
    /** This check of feedback that rests on a result that Reviews says has ended. */
    public FeedbackCheck withEndedResult() {
        return new FeedbackCheck(
                stage, false, FeedbackStopReason.REVIEWED_VERSION_CHANGED, checkedAt, facts.notCurrent());
    }
}
