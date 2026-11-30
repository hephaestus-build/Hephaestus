package de.tum.cit.aet.hephaestus.mentor.checkin;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.DayOfWeek;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** A new check-in. A repeated {@code requestId} returns the first check-in. */
public record CreateCheckInRequestDTO(
        @NonNull @NotNull UUID requestId,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean aboutGoal,
        @NonNull @NotNull DayOfWeek weekday,

        @NonNull @NotNull @Pattern(regexp = CheckIns.LOCAL_TIME) @Schema(example = "09:00")
        String localTime,

        @NonNull @NotNull @Schema(example = "Europe/Berlin") String timeZone) {}
