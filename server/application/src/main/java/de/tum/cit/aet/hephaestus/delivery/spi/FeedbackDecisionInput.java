package de.tum.cit.aet.hephaestus.delivery.spi;

import org.jspecify.annotations.Nullable;

public record FeedbackDecisionInput(
        FeedbackDecisionAction action,
        @Nullable FeedbackDecisionReason reason,
        @Nullable String note) {}
