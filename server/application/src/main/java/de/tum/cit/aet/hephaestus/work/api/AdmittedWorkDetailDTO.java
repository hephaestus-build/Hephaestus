package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.MergeRequestDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PullRequestDetailDTO;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes.ActivityOutcomeDTO;
import de.tum.cit.aet.hephaestus.work.spi.DocumentDetailDTO;
import de.tum.cit.aet.hephaestus.work.spi.FigJamDetailDTO;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkResultDTO;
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
        @Nullable DocumentDetailDTO outline,
        @Nullable FigJamDetailDTO figma,
        @NonNull List<SourceOccurrenceDTO> history,
        @Nullable Integer omitted,
        @Nullable List<WorkResultDTO> results) {
    public AdmittedWorkDetailDTO {
        relations = List.copyOf(relations);
        history = List.copyOf(history);
        if (results != null) results = List.copyOf(results);
    }
}
