package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes.ActivityOutcomeDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkResultDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "WorkItemPage", description = "What every tool's item has in common, for one reader")
public record WorkItemPageDTO(
        @NonNull AdmittedWorkItemDTO item,

        @Nullable @Schema(description = "The revision that the content of the same answer shows")
        String revision,

        @NonNull Instant asOf,
        @NonNull List<WorkRelationDTO> relations,
        @Nullable ActivityOutcomeDTO outcome,
        @Nullable List<WorkResultDTO> results) {
    public WorkItemPageDTO {
        relations = List.copyOf(relations);
        if (results != null) results = List.copyOf(results);
    }
}
