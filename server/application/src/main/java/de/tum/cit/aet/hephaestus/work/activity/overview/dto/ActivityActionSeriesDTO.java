package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(
        description =
                "Actions in the selected range by UTC day and week, oldest first. Weeks start on Monday. Empty periods are omitted.")
public record ActivityActionSeriesDTO(
        @NonNull List<ActivityActionBucketDTO> days,
        @NonNull List<ActivityActionBucketDTO> weeks) {
    public record ActivityActionBucketDTO(
            @NonNull Instant start, @NonNull List<ActivityActionDTO> actions) {}
}
