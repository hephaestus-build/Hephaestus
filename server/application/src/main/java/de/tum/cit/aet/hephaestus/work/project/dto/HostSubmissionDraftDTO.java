package de.tum.cit.aet.hephaestus.work.project.dto;

import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Work that an editor host captured, as it sends it for a preview or a submission. The path names the team project;
 * {@code itemId} names an item of that team that this is the next version of, or is absent for new work.
 *
 * <p>The title and the note are bounded in UTF-16 units, at twice their limit in code points, so no code point limit
 * that the port applies refuses less than this does.
 */
public record HostSubmissionDraftDTO(
        @Nullable Long itemId,
        @NotNull @NonNull String kind,
        @NotNull @NonNull String normalizer,
        @NotNull @NonNull @Schema(format = "byte") String document,

        @Size(max = 2 * TeamSubmissions.MAX_TITLE_LENGTH) @Nullable
        String title,

        @Valid @Nullable HostSubmissionNoteDTO note,

        @Schema(description = HostSubmissionDraftDTO.LIVE_LINK_DESCRIPTION) @Nullable
        URI liveLink) {

    static final String LIVE_LINK_DESCRIPTION =
            "Optional. Where the team opens the work today: HTTPS on figma.com or www.figma.com for the Figma plugin.";

    public record HostSubmissionNoteDTO(
            @NotNull @NonNull @Size(max = 2 * TeamSubmissions.MAX_NOTE_LENGTH)
            String text,

            @NotNull @NonNull Boolean sharedWithReview) {}
}
