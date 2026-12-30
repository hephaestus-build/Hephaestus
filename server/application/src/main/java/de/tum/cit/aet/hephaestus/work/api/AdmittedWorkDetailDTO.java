package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes.ActivityOutcomeDTO;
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
        @Nullable WorkDiscussionDTO discussion) {
    public AdmittedWorkDetailDTO {
        relations = List.copyOf(relations);
    }
}
