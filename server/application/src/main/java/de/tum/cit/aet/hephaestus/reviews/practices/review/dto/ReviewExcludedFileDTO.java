package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemExclusionReason;
import io.swagger.v3.oas.annotations.media.Schema;

/** A file that the inventory left out before planning. It has no pairs. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewExcludedFileDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String path,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemExclusionReason reason) {}
