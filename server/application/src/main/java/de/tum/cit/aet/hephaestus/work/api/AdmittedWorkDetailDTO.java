package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.MergeRequestDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PullRequestDetailDTO;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes.ActivityOutcomeDTO;
import de.tum.cit.aet.hephaestus.work.spi.FigJamDetailDTO;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkResultDTO;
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

        @Nullable List<WorkResultDTO> results,

        @Nullable @Schema(description = "What the reader can ask Hephaestus to do with this work; absent if not known")
        List<WorkActionDTO> actions) {
    public AdmittedWorkDetailDTO {
        relations = List.copyOf(relations);
        history = List.copyOf(history);
        if (results != null) results = List.copyOf(results);
        if (actions != null) actions = List.copyOf(actions);
    }
}
