package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What happened to each repository of a request to include some, in the order of the request")
public record IncludedRepositoriesDTO(@NonNull List<IncludedRepositoryDTO> results) {

    @Schema(description = "One repository of the request, included or refused")
    public record IncludedRepositoryDTO(
            @NonNull @Schema(description = "ID of the repository in GitHub")
            String nativeId,

            @Nullable @Schema(description = "The included repository; absent if it was refused")
            ConnectionRepositoryDTO repository,

            @Nullable @Schema(description = "Why it was refused, in one sentence; absent if it is included")
            String refusal) {}
}
