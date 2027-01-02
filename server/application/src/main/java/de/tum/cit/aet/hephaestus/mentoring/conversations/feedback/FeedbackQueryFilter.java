package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.web.TimeWindow;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewFeedbackSort;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;

public record FeedbackQueryFilter(
        @Nullable UUID reviewId,

        @Positive @Schema(type = "string", pattern = "^[1-9][0-9]*$") @Nullable
        Long itemId,

        @Nullable String itemKind,
        @Nullable String practiceSlug,

        @Schema(description = "The tool of the work that the feedback is about, for example GITHUB")
        @Pattern(regexp = "[A-Z][A-Z0-9_]{0,62}")
        @Nullable
        String tool,

        @Nullable Boolean withdrawn,
        @Nullable ReviewFeedbackSort sort,

        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable
        Instant from,

        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable
        Instant to) {
    public FeedbackQueryFilter {
        new TimeWindow(from, to);
        if (itemKind != null) new ItemKind(itemKind);
        sort = sort == null ? ReviewFeedbackSort.NEWEST : sort;
    }
}
