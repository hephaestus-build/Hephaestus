package de.tum.cit.aet.hephaestus.reviews.disputes.dto;

import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeDecision;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The decision about what a reader said. CORRECTED needs what is right instead, and nothing else has it. */
public record DisputeDecisionRequestDTO(
        @NonNull DisputeDecision decision,

        @NotBlank @Size(max = 4000) @NonNull String reason,

        @Schema(description = "The right answer, for a check") @Valid @Nullable
        CorrectAnswerDTO answer,

        @Schema(description = "Whom the answer is about, out of the people that it names, when only they were wrong")
        @Size(max = 100)
        @Nullable
        List<@NonNull Long> people,

        @Schema(description = "The right sentence, for a finding") @Size(max = 255) @Nullable
        String statement,

        @Schema(
                description =
                        "The version of the finding that the admin saw. Absent for a check, and when nothing changed the"
                                + " finding since the dispute")
        @Nullable
        UUID findingVersion,

        @Schema(description = "The version of each finding that explained the corrected answer and is wrong too")
        @Size(max = 100)
        @Nullable
        List<@NonNull UUID> withdrawnFindings) {
    public DisputeDecisionRequestDTO {
        people = people == null ? null : List.copyOf(people);
        withdrawnFindings = withdrawnFindings == null ? null : List.copyOf(withdrawnFindings);
    }

    /** Exactly one of option and value when it is answered, and neither otherwise. */
    public record CorrectAnswerDTO(
            @NonNull AnswerStatus status,
            @Nullable String optionKey,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total) {}
}
