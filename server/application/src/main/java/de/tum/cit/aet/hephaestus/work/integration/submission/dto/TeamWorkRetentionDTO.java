package de.tum.cit.aet.hephaestus.work.integration.submission.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** How long a workspace keeps its project teams' submitted work. */
public record TeamWorkRetentionDTO(
        @Schema(
                description = "The default project end. Absent while none is set: each version then ends 365 days"
                        + " after it was submitted.")
        @Nullable
        LocalDate defaultProjectEndsOn,

        @Schema(
                description = "When the work ends: the start of the day after the default project end plus the keep"
                        + " period, in UTC. Absent while no default project end is set. A version never ends later than"
                        + " 365 days after it was submitted.")
        @Nullable
        Instant keepUntil,

        @Schema(description = "How long the instance keeps work after the default project end, as an ISO-8601 period.")
        @NonNull
        String keepAfterProjectEnd,

        @Schema(
                description = "The earliest end of a version that members can still read. It can be earlier than"
                        + " keepUntil, because a stored end never moves later. Absent when no such version exists.")
        @Nullable
        Instant earliestStoredEnd) {}
