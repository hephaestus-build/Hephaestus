package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

@Schema(description = "Pause or resume a collection. Its documents stay")
public record UpdateConnectionCollectionRequestDTO(
        @NonNull @NotNull Boolean paused) {}
