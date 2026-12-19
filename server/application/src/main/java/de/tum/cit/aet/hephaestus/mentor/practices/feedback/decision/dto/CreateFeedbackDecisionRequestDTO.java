package de.tum.cit.aet.hephaestus.mentor.practices.feedback.decision.dto;

import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionReason;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

public record CreateFeedbackDecisionRequestDTO(
        @NotNull FeedbackDecisionAction action,
        @Nullable FeedbackDecisionReason reasonCode,
        @Nullable @Size(max = 500) String note) {}
