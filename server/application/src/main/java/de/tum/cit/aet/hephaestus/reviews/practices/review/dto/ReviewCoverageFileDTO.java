package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** One file of a review and its MEMBER-level pairs. It carries no file content. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewCoverageFileDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String path,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewPairDTO> pairs) {}
