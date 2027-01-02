package de.tum.cit.aet.hephaestus.context.evidence.host.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Work that an editor host captured for a review. The path names the workspace.
 */
public record HostCaptureDraftDTO(
        @Schema(description = "The kind of work: design.board for a board of the Figma plugin") @NotNull @NonNull
        String kind,

        @NotNull @NonNull String normalizer,
        @NotNull @NonNull @Schema(format = "byte") String document,

        @Size(max = 2 * BoardCaptures.MAX_TITLE_LENGTH) @Nullable
        String title,

        @Schema(description = HostCaptureDraftDTO.SOURCE_KEY_DESCRIPTION) @NotNull @NonNull
        UUID sourceKey,

        @Schema(description = HostCaptureDraftDTO.EXTENT_DESCRIPTION) @NotNull @NonNull
        CapturedExtent extent) {

    static final String EXTENT_DESCRIPTION = "How much of the page the document holds: WHOLE_PAGE for everything on the"
            + " page that the board is on, PART_OF_PAGE for less, such as a selection. WHOLE_PAGE says nothing about"
            + " the other pages of the file. The review states it, because the document cannot tell.";

    static final String SOURCE_KEY_DESCRIPTION = "A random key that the editor makes for the captured node and keeps on"
            + " it. A capture with the same key is the next version of the same board, whoever sends it. A member of"
            + " the workspace who presents the key reads the reviews of that board. It names no person and no"
            + " content.";
}
