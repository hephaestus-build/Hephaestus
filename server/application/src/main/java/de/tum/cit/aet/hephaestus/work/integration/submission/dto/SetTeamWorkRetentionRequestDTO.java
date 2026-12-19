package de.tum.cit.aet.hephaestus.work.integration.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record SetTeamWorkRetentionRequestDTO(
        @Schema(description = "The default project end: the last day of the workspace's project work.")
        @NonNull
        @NotNull
        LocalDate defaultProjectEndsOn,

        @Schema(
                description = "Set to true to apply a change that ends submitted work earlier than planned. Such a"
                        + " change cannot be undone; without it the request answers 409 retention-shortens.")
        @Nullable
        Boolean confirm) {}
