package de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** A drawing of a text that an admin reads before a decision. */
public record ShownPictureDTO(
        String fileName,
        String svg,

        @Schema(description = "The same digest means the same drawing")
        String digest) {}
