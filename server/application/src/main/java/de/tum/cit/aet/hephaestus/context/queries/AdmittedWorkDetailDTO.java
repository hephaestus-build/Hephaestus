package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityOutcomes.ActivityOutcomeDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FigJamDetailDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkCheckDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.MergeRequestDetailDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.PullRequestDetailDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record AdmittedWorkDetailDTO(
        @NonNull AdmittedWorkItemDTO item,
        @Nullable String revision,
        @NonNull Instant asOf,
        @NonNull List<WorkRelationDTO> relations,
        @Nullable ActivityOutcomeDTO outcome,
        @Nullable WorkDiscussionDTO discussion,
        @Nullable PullRequestDetailDTO github,
        @Nullable MergeRequestDetailDTO gitlab,
        @Nullable FigJamDetailDTO figma,
        @NonNull List<SourceOccurrenceDTO> history,

        @Nullable @Schema(description = "True if older events than the listed ones are stored; absent otherwise")
        Boolean earlier,

        @Nullable List<WorkCheckDTO> checks,

        @Nullable @Schema(description = "What the reader can ask Hephaestus to do with this work; absent if not known")
        List<WorkActionDTO> actions) {
    public AdmittedWorkDetailDTO {
        relations = List.copyOf(relations);
        history = List.copyOf(history);
        if (checks != null) checks = List.copyOf(checks);
        if (actions != null) actions = List.copyOf(actions);
    }
}
