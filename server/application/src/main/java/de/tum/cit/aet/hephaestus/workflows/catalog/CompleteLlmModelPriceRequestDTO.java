package de.tum.cit.aet.hephaestus.workflows.catalog;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

@Schema(
        description = "Supply at least one missing cache rate in USD per million tokens. A saved rate cannot change.",
        minProperties = 1)
public record CompleteLlmModelPriceRequestDTO(
        @Nullable @PositiveOrZero @Digits(integer = 7, fraction = 8)
        BigDecimal per1mCacheReadUsd,

        @Nullable @PositiveOrZero @Digits(integer = 7, fraction = 8)
        BigDecimal per1mCacheWriteUsd) {}
