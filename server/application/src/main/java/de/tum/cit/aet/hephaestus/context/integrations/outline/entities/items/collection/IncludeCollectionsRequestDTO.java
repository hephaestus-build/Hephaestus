package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The collections to include in what an Outline connection reads")
public record IncludeCollectionsRequestDTO(
        @NonNull @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid CollectionToIncludeDTO> collections) {

    @Schema(description = "One collection to include")
    public record CollectionToIncludeDTO(
            @NonNull @NotBlank @Size(max = 64) @Schema(description = "ID of the collection in Outline")
            String nativeId) {}
}
