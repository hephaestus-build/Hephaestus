package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What happened to each collection of a request to include some, in the order of the request")
public record IncludedCollectionsDTO(@NonNull List<IncludedCollectionDTO> results) {

    @Schema(description = "One collection of the request, included or refused")
    public record IncludedCollectionDTO(
            @NonNull @Schema(description = "ID of the collection in Outline")
            String nativeId,

            @Nullable @Schema(description = "The included collection; absent if it was refused")
            ConnectionCollectionDTO collection,

            @Nullable @Schema(description = "Why it was refused, in one sentence; absent if it is included")
            String refusal) {}
}
