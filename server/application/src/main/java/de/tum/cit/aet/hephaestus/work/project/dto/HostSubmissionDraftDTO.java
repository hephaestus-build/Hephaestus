package de.tum.cit.aet.hephaestus.work.project.dto;

import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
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
        URI liveLink,

        @Schema(description = HostSubmissionDraftDTO.SOURCE_KEY_DESCRIPTION) @Nullable
        UUID sourceKey,

        @Schema(description = HostSubmissionDraftDTO.EXTENT_DESCRIPTION) @Nullable
        CapturedExtent extent) {

    static final String LIVE_LINK_DESCRIPTION =
            "Optional. Where the team opens the work today: HTTPS on figma.com or www.figma.com for the Figma plugin.";

    static final String SOURCE_KEY_DESCRIPTION = "Optional. A random key that the editor makes for this submission"
            + " and keeps on the captured node, so that the node finds this item's reviews again. It names no person,"
            + " team or content.";

    static final String EXTENT_DESCRIPTION = "Optional. How much of the page the document holds: WHOLE_PAGE for"
            + " everything on the page that the board is on, PART_OF_PAGE for less, such as a selection. WHOLE_PAGE says"
            + " nothing about the other pages of the file. Without it, the review states that it is not known whether the"
            + " whole page was sent.";

    public record HostSubmissionNoteDTO(
            @NotNull @NonNull @Size(max = 2 * TeamSubmissions.MAX_NOTE_LENGTH)
            String text,

            @NotNull @NonNull Boolean sharedWithReview) {}
}
