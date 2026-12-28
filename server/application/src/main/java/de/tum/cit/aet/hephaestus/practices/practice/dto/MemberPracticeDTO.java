package de.tum.cit.aet.hephaestus.practices.practice.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.version.PracticeGuidance;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record MemberPracticeDTO(
        @Schema(pattern = "^[1-9][0-9]*$") String id,
        String slug,
        String name,
        String kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        GroupRefDTO group,

        int version,
        ReviewedByKind reviewedBy,
        boolean sendsFeedback,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String description) {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Page(MemberPracticeDTO practice, PracticeGuidance guidance) {}
}
