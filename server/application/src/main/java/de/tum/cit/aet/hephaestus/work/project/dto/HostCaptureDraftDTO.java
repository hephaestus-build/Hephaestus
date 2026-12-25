package de.tum.cit.aet.hephaestus.work.project.dto;

import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Work that an editor host captured for a member's private review. The path names the workspace, and no team has it.
 */
public record HostCaptureDraftDTO(
        @Schema(description = "The kind of work: design.board for a board of the Figma plugin") @NotNull @NonNull
        String kind,

        @NotNull @NonNull String normalizer,
        @NotNull @NonNull @Schema(format = "byte") String document,

        @Size(max = 2 * TeamSubmissions.MAX_TITLE_LENGTH) @Nullable
        String title,

        @Schema(description = HostCaptureDraftDTO.SOURCE_KEY_DESCRIPTION) @NotNull @NonNull
        UUID sourceKey,

        @Schema(description = HostCaptureDraftDTO.EXTENT_DESCRIPTION) @NotNull @NonNull
        CapturedExtent extent) {

    static final String EXTENT_DESCRIPTION = "How much of the page the document holds: WHOLE_PAGE for everything on the"
            + " page that the board is on, PART_OF_PAGE for less, such as a selection. WHOLE_PAGE says nothing about"
            + " the other pages of the file. The review states it, because the document cannot tell.";

    static final String SOURCE_KEY_DESCRIPTION = "A random key that the editor makes for the captured node and keeps on"
            + " it. The next capture of the node with the same key is the next version of the same work. It names no"
            + " person and no content. Another member's work with the same key is separate.";
}
