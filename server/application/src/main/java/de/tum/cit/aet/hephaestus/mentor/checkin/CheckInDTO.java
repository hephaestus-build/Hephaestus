package de.tum.cit.aet.hephaestus.mentor.checkin;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** An agreed weekly check-in. The server computes its next occurrence, so the client never does. */
public record CheckInDTO(
        @NonNull UUID id,
        @NonNull CheckInState state,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "True when it follows up the account goal")
        boolean aboutGoal,

        @NonNull DayOfWeek weekday,

        @NonNull @Schema(description = "When it is due, as HH:mm in timeZone", example = "09:00")
        String localTime,

        @NonNull @Schema(description = "The person's IANA zone id", example = "Europe/Berlin")
        String timeZone,

        @Schema(description = "The next occurrence; absent while PAUSED or STOPPED") @Nullable
        Instant nextOccurrenceAt,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "For the stale-edit check")
        long revision) {}
