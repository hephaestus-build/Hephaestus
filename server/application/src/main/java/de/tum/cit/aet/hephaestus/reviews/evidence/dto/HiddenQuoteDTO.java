package de.tum.cit.aet.hephaestus.reviews.evidence.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** Why a quote has no words here: the reader cannot open the quoted work in its tool now. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record HiddenQuoteDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The address of the quoted work in its tool, when it has one")
        @Nullable
        String url) {}
