package de.tum.cit.aet.hephaestus.reviews.workflows.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** A property that is absent stays as it is. */
public record ChangeWorkflowSettingDTO(
        @Nullable Boolean on,

        @Schema(description = "Each event that starts a review. The other events of the workflow are then off")
        @Size(max = 50)
        @Nullable
        Set<@NotNull @Size(max = 64) String> events) {}
