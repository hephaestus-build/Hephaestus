package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.ToolWork;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkDurationsDTO;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record GitLabInsightsDTO(
        @Nullable WorkCountDTO mergeRequests,
        @Nullable WorkCountDTO issues,
        @NonNull List<WorkDurationsDTO> durations,
        @NonNull List<GitLabPlaceDTO> projects) {
    public record GitLabPlaceDTO(
            @NonNull String projectId,
            ToolWork.@Nullable WorkPlaceCountsDTO mergeRequests,
            ToolWork.@Nullable WorkPlaceCountsDTO issues) {}
}
