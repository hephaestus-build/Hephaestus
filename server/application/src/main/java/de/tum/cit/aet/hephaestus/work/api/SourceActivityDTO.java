package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes.ActivityOutcomeDTO;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record SourceActivityDTO(
        @NonNull String itemId,
        @NonNull Visible reference,
        @Nullable Visible author,
        @NonNull List<SourceOccurrenceDTO> occurrences,
        @NonNull List<SourceActionDTO> actions,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int omitted,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hasLinkedWork,
        @Nullable ActivityOutcomeDTO outcome,
        @Nullable ActivityWorkDTO scm,
        @Nullable Integer replyCount,
        @Nullable List<Visible> participants,
        @Nullable Visible lastEditor,
        @Nullable Integer stickyCount,
        @Nullable CheckState pipelineStatus,
        @Nullable Integer approvalCount,
        @Nullable List<LabelInfoDTO> labels) {
    public record SourceActionDTO(
            @NonNull String kind,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int count) {}
}
