package de.tum.cit.aet.hephaestus.mentoring.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record FeedbackCheck(
        FeedbackCheckStage stage,
        boolean allowed,
        @Nullable FeedbackStopReason reason,
        Instant checkedAt,
        FeedbackCheckFacts facts) {
    /** This check of feedback that rests on a result that Reviews says no longer holds. */
    public FeedbackCheck withEndedResult(boolean workChanged) {
        if (!allowed
                && (!workChanged
                        || (reason != FeedbackStopReason.REVIEWED_VERSION_CHANGED
                                && reason != FeedbackStopReason.PRACTICE_CHANGED))) return this;
        return new FeedbackCheck(
                stage,
                false,
                FeedbackStopReason.versionChange(workChanged, reason == FeedbackStopReason.PRACTICE_CHANGED),
                checkedAt,
                facts.notCurrent());
    }
}
