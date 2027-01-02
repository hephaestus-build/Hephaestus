package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record FeedbackCheck(
        FeedbackCheckStage stage,
        boolean allowed,
        @Nullable FeedbackStopReason reason,
        Instant checkedAt,
        FeedbackCheckFacts facts) {}
