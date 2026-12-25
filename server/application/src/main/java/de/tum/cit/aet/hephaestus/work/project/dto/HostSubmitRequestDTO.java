package de.tum.cit.aet.hephaestus.work.project.dto;

import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmissionDraftDTO.HostSubmissionNoteDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A draft and the key that the host made for this one submission. A retry with the same key and draft answers the
 * version that the first attempt stored; the same key with another draft is refused.
 */
public record HostSubmitRequestDTO(
        @Nullable Long itemId,
        @NotNull @NonNull String kind,
        @NotNull @NonNull String normalizer,
        @NotNull @NonNull @Schema(format = "byte") String document,
        @Nullable String title,
        @Valid @Nullable HostSubmissionNoteDTO note,

        @Schema(description = HostSubmissionDraftDTO.LIVE_LINK_DESCRIPTION) @Nullable
        URI liveLink,

        @Schema(description = HostSubmissionDraftDTO.SOURCE_KEY_DESCRIPTION) @Nullable
        UUID sourceKey,

        @Schema(description = HostSubmissionDraftDTO.EXTENT_DESCRIPTION) @Nullable
        CapturedExtent extent,

        @NotNull @NonNull UUID requestKey) {

    public HostSubmissionDraftDTO draft() {
        return new HostSubmissionDraftDTO(itemId, kind, normalizer, document, title, note, liveLink, sourceKey, extent);
    }
}
