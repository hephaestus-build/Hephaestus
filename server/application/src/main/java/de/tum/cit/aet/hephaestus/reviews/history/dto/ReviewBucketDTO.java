package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.privacy.counts.SmallCounts;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(
        description =
                "One UTC day, week or month. Its checks leave out personal reviews. A count read from 1 to "
                        + (SmallCounts.MINIMUM - 1)
                        + " reviews is null. A total can be null when a part is withheld in this response."
                        + " 0 is shown when its group is shown. When the whole bucket is withheld, every count is null, including 0.")
public record ReviewBucketDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant start,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer reviews,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer checks,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer feedback) {}
