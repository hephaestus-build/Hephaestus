package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The answer in the words of the version that asked the question. */
public record WorkCheckDTO(
        @NonNull UUID checkId,
        @NonNull String question,

        @NonNull @Schema(ref = "#/components/schemas/AnswerStatus")
        String status,

        @Nullable @Schema(ref = "#/components/schemas/InconclusiveReason")
        String inconclusiveReason,

        @Nullable String answer,

        @Nullable @Schema(ref = "#/components/schemas/Interpretation")
        String interpretation,

        @Nullable BigDecimal value,
        @Nullable BigDecimal total,
        @Nullable String unit,
        @Nullable String explanation) {}
