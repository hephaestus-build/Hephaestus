package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

@Schema(description = "Makes this connection the one that reviews and writes in the repository")
public record UpdateConnectionRepositoryRequestDTO(
        @NonNull
        @NotNull
        @AssertTrue
        @Schema(
                description = "Always true. To take it back, send it to another connection that reads the repository",
                requiredMode = Schema.RequiredMode.REQUIRED)
        Boolean acting) {}
