package de.tum.cit.aet.hephaestus.mentor.checkin;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.DayOfWeek;
import org.jspecify.annotations.NonNull;

/** When an accepted weekly reflection comes. */
public record ReflectionScheduleDTO(
        @NonNull @NotNull DayOfWeek weekday,

        @NonNull @NotNull @Pattern(regexp = CheckIns.LOCAL_TIME) @Schema(example = "16:00")
        String localTime,

        @NonNull @NotNull @Schema(example = "Europe/Berlin") String timeZone) {}
