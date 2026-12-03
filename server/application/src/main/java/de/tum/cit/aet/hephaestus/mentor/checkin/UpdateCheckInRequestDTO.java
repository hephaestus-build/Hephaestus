package de.tum.cit.aet.hephaestus.mentor.checkin;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.DayOfWeek;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Pause, Resume, Stop or a schedule edit, under the stale-revision check. A schedule field that is left out keeps its
 * value: this is a partial update. {@code revision} is boxed: the HTTP mapper reads a missing primitive as zero, and a
 * missing revision must be a bad request, not a stale one.
 */
public record UpdateCheckInRequestDTO(
        @NonNull @NotNull CheckInState state,
        @NonNull @NotNull Long revision,
        @Nullable DayOfWeek weekday,

        @Nullable @Pattern(regexp = CheckIns.LOCAL_TIME) @Schema(example = "09:00")
        String localTime,

        @Nullable @Schema(example = "Europe/Berlin") String timeZone) {}
