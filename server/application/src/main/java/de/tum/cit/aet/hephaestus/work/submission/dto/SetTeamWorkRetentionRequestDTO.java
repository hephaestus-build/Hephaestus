package de.tum.cit.aet.hephaestus.work.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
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
                description = "Confirms a change that ends submitted work earlier than planned, which cannot be"
                        + " undone. Omit it from the first request. To accept the change, send the three values from the"
                        + " 409 retention-shortens answer. If the change still ends work earlier and they differ from"
                        + " the current values, the request answers 409 again with the current ones. If the change ends"
                        + " no work earlier, a complete confirm is ignored.")
        @Nullable
        @Valid
        TeamWorkShorteningDTO confirm) {}
