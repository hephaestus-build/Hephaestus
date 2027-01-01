package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkCheckDTO(
        @NonNull UUID checkId,
        @NonNull String practiceName,

        @NonNull @Schema(ref = "#/components/schemas/CheckOutcome")
        String outcome,

        @Nullable String explanation) {}
