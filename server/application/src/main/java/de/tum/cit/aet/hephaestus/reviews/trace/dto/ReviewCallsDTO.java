package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import de.tum.cit.aet.hephaestus.practices.contract.WorkflowMetaDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record ReviewCallsDTO(
        @NonNull UUID reviewId,
        @NonNull ReviewContentState contentState,
        @NonNull List<ReviewCallDTO> calls,
        @NonNull List<WorkflowDTO> workflows) {

    public record WorkflowDTO(
            @Nullable String practiceSlug,
            @NonNull String name,
            @NonNull WorkflowMetaDTO meta) {}
}
