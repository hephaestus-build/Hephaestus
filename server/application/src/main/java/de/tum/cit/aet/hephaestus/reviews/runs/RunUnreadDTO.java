package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

/** Linked work that a read could not open, such as {@code owner/repo#1}, and the reason. */
public record RunUnreadDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        String reference,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) SourceOperations.@NonNull UnreadReason reason) {}
