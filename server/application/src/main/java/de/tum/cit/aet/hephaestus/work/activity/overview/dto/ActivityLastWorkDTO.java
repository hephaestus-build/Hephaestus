package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO.ActivityWorkReferenceDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "The latest activity of a person in a time range")
public record ActivityLastWorkDTO(
        @NonNull @Schema(description = "When it happened") Instant occurredAt,

        @Nullable
        @Schema(
                description = "The pull request or issue; null when it, or the review or comment the activity was,"
                        + " is no longer known or was deleted upstream")
        ActivityWorkReferenceDTO work) {}
