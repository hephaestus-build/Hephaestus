package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.work.activity.overview.ToolWork;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkDurationsDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkCountDTO;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record GitHubInsightsDTO(
        @Nullable WorkCountDTO pullRequests,
        @Nullable WorkCountDTO issues,
        @NonNull List<WorkDurationsDTO> durations,
        @NonNull List<GitHubPlaceDTO> repositories) {
    public record GitHubPlaceDTO(
            @NonNull String repositoryId,
            ToolWork.@Nullable WorkPlaceCountsDTO pullRequests,
            ToolWork.@Nullable WorkPlaceCountsDTO issues) {}
}
