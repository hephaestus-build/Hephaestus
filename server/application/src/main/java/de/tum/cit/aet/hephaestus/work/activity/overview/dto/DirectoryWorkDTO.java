package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO.WorkItemType;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Work in the repositories that the reader may read, without the reader's personal assignments or their review results. */
public record DirectoryWorkDTO(
        @NonNull List<OpenItemDTO> open,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasMore,
        @Nullable ActivityLastWorkDTO lastActivity) {
    public record OpenItemDTO(
            @NonNull WorkItemType type,
            @NonNull String repository,
            @NonNull Integer number,
            @NonNull String title,
            @Nullable String htmlUrl,
            @NonNull List<ReviewerDTO> reviewers,
            @Nullable Instant openedAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean draft,

            @Nullable ReviewDecision reviewDecision) {}
}
