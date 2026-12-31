package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.activity.overview.ToolWork;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkDurationsDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkCountDTO;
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
