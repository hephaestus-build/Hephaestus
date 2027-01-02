package de.tum.cit.aet.hephaestus.reviews.disputes.dto;

import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeAbout;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** What a reader says against one answer or against one version of a finding. */
public record DisputeRequestDTO(
        @Schema(description = "The id of the check, or the version id of the finding") @NonNull
        UUID target,

        @Schema(description = "CLAIM and EVIDENCE are about a finding, the others about a check") @NonNull
        DisputeAbout about,

        @Schema(description = "Everyone who can read the review reads it, with the name of its writer")
        @NotBlank
        @Size(max = 4000)
        @NonNull
        String reason) {}
