package de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/** A drawing of a text that an admin reads before a decision. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ShownPictureDTO(
        String fileName,
        String svg,

        @Schema(description = "The same digest means the same drawing")
        String digest) {}
