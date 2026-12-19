package de.tum.cit.aet.hephaestus.workspaces.practices.review.setup;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.hibernate.validator.constraints.UniqueElements;
import org.jspecify.annotations.NonNull;

public record OfferTeamReviewSetupRequestDTO(
        @ArraySchema(
                arraySchema =
                        @Schema(
                                description =
                                        "Active practices in this workspace that review the same kind of team work."),
                schema = @Schema(implementation = Long.class, minimum = "1"),
                uniqueItems = true)
        @NonNull
        @NotNull
        @Size(min = 1, max = 20)
        @UniqueElements
        List<@NotNull @Positive Long> practiceIds,

        @Schema(
                description =
                        "Use a new ID for each offer. Reuse it with the same team and set of practices to get the same setup.")
        @NonNull
        @NotNull
        UUID requestKey) {}
