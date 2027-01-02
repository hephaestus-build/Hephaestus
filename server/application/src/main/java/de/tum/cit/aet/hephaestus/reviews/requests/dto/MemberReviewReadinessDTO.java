package de.tum.cit.aet.hephaestus.reviews.requests.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Whether and how the workspace reviews one member's work, from the rules that start and admit a review. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record MemberReviewReadinessDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Why a review of your work cannot start now, or null if activity can start one."
                        + " The rules for a repository and for a specific item apply when the work arrives.")
        @Nullable
        ReviewReadinessBlocker blocker,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The events, such as pull_request.opened, that can start a Workflow about your work."
                        + " A review also needs a matching item and a null blocker.")
        List<String> events) {
    public MemberReviewReadinessDTO {
        events = List.copyOf(events);
    }
}
