package de.tum.cit.aet.hephaestus.integration.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** How long a workspace keeps its project teams' submitted work. */
public record TeamWorkRetentionDTO(
        @Schema(
                description = "The course end. Absent while none is set: each version then ends 365 days after it was"
                        + " submitted.")
        @Nullable
        LocalDate courseEndsOn,

        @Schema(
                description = "When the work ends: the start of the day after the course end plus the keep period, in"
                        + " UTC. Absent while no course end is set. A version never ends later than 365 days after it"
                        + " was submitted.")
        @Nullable
        Instant keepUntil,

        @Schema(description = "How long the instance keeps work after the course end, as an ISO-8601 period.") @NonNull
        String keepAfterCourseEnd,

        @Schema(
                description = "The earliest end of a version that members can still read. It can be earlier than"
                        + " keepUntil, because a stored end never moves later. Absent when no such version exists.")
        @Nullable
        Instant earliestStoredEnd) {}
