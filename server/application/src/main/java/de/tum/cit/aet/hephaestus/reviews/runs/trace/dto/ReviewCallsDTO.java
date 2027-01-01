package de.tum.cit.aet.hephaestus.reviews.runs.trace.dto;

import de.tum.cit.aet.hephaestus.learning.contract.WorkflowMetaDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

public record ReviewCallsDTO(
        @NonNull UUID reviewId,
        @NonNull ReviewContentState contentState,
        @NonNull List<ReviewCallDTO> calls,
        @NonNull List<WorkflowDTO> workflows) {

    public record WorkflowDTO(
            @NonNull List<String> practiceSlugs,
            @NonNull String name,
            @NonNull WorkflowMetaDTO meta) {}
}
