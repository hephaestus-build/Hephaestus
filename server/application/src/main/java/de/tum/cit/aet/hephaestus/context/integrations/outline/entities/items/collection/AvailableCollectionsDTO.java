package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The collections that an Outline connection can read and does not include")
public record AvailableCollectionsDTO(@NonNull List<AvailableCollectionDTO> collections) {

    @Schema(description = "A collection that an admin can include")
    public record AvailableCollectionDTO(
            @NonNull @Schema(description = "ID of the collection in Outline")
            String nativeId,

            @NonNull String name) {}
}
