package de.tum.cit.aet.hephaestus.reviews.workflows.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

public record CheckAgainstPracticeDTO(
        @Schema(
                description = "The kind of work that the practice applies to",
                allowableValues = {"pull_request", "issue", "thread", "document", "design"})
        @NonNull
        String itemKind) {}
