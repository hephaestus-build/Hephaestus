package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A person's confirmation of a command. {@code revision} is the card's revision that the preview showed.
 * {@code problemId} names a problem of the card for {@code EXCLUDE_PROBLEM} and {@code INCLUDE_PROBLEM} only.
 */
public record CardCommandRequest(
        @Schema(description = "The client's ID of this confirmation. The same ID again returns the stored command.")
        @NonNull
        @NotNull
        UUID operationId,

        @NonNull @NotBlank String revision,
        @NonNull @NotNull CardCommandKind command,
        @Nullable UUID problemId) {}
