package de.tum.cit.aet.hephaestus.mentor.checkin;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.DayOfWeek;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/**
 * A new check-in. A repeated {@code requestId} returns the first check-in. {@code aboutGoal} is boxed: the HTTP mapper
 * reads a missing primitive as its default, and a missing choice must be a bad request, not a check-in without the goal.
 */
public record CreateCheckInRequestDTO(
        @NonNull @NotNull UUID requestId,
        @NonNull @NotNull Boolean aboutGoal,
        @NonNull @NotNull DayOfWeek weekday,

        @NonNull @NotNull @Pattern(regexp = CheckIns.LOCAL_TIME) @Schema(example = "09:00")
        String localTime,

        @NonNull @NotNull @Schema(example = "Europe/Berlin") String timeZone) {}
