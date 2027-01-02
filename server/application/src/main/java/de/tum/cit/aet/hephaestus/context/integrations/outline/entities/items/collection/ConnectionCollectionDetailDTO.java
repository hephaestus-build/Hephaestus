package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "One collection of an Outline connection, and what its end does")
public record ConnectionCollectionDetailDTO(
        @NonNull ConnectionCollectionDTO collection,
        @NonNull CollectionEndingDTO ending) {

    @Schema(description = "What the end of a collection removes and keeps")
    public record CollectionEndingDTO(
            @NonNull @Schema(description = "Codes of the types of work that are removed from Hephaestus")
            List<String> removes,

            @NonNull @Schema(description = "What stays, in sentences")
            List<String> keeps) {}
}
