package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityOutcomes.ActivityOutcomeDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkCheckDTO;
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
        @Nullable List<WorkCheckDTO> checks,

        @Nullable @Schema(description = "What the reader can ask Hephaestus to do with this work; absent if not known")
        List<WorkActionDTO> actions) {
    public WorkItemPageDTO {
        relations = List.copyOf(relations);
        if (checks != null) checks = List.copyOf(checks);
        if (actions != null) actions = List.copyOf(actions);
    }
}
