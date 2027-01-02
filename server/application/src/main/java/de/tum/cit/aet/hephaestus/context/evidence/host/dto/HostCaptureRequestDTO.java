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
 * A draft and the key that the host made for this one submission. A retry with the same key and draft answers the
 * version that the first attempt stored; the same key with another draft is refused.
 */
public record HostCaptureRequestDTO(
        @NotNull @NonNull String kind,
        @NotNull @NonNull String normalizer,
        @NotNull @NonNull @Schema(format = "byte") String document,

        @Size(max = 2 * BoardCaptures.MAX_TITLE_LENGTH) @Nullable
        String title,

        @Schema(description = HostCaptureDraftDTO.SOURCE_KEY_DESCRIPTION) @NotNull @NonNull
        UUID sourceKey,

        @Schema(description = HostCaptureDraftDTO.EXTENT_DESCRIPTION) @NotNull @NonNull
        CapturedExtent extent,

        @NotNull @NonNull UUID requestKey) {

    public HostCaptureDraftDTO draft() {
        return new HostCaptureDraftDTO(kind, normalizer, document, title, sourceKey, extent);
    }
}
