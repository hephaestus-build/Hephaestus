package de.tum.cit.aet.hephaestus.work.spi;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkResultDTO(
        @NonNull UUID resultId,
        @NonNull String practiceName,

        @NonNull @Schema(ref = "#/components/schemas/ResultOutcome")
        String outcome,

        @Nullable String explanation) {}
