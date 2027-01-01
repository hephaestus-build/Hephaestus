package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.ToolWork;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkDurationsDTO;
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
