package de.tum.cit.aet.hephaestus.reviews.evidence.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CitationProofDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "VERIFIED")
        String status,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String itemSha256) {
    public CitationProofDTO {
        if (!"VERIFIED".equals(status)) {
            throw new IllegalArgumentException("Invalid status");
        }
    }
}
