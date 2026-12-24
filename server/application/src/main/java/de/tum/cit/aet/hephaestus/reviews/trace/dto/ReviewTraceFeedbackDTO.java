package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfResults;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewTraceFeedbackDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "False when the feedback could not be loaded. Then the lists are empty and say nothing.")
        boolean loaded,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OnWork> onWork,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Feedback for a person's own practice page. It is private to that person, so nothing"
                        + " more is told about it.")
        List<OnPracticePage> onPracticePage) {
    public ReviewTraceFeedbackDTO {
        onWork = List.copyOf(onWork);
        onPracticePage = List.copyOf(onPracticePage);
    }

    /** Feedback on the reviewed work. {@code resultIds} can name a result of another review. */
    @Schema(name = "ReviewTraceFeedbackOnWork")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record OnWork(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            UUID id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<UUID> resultIds,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            FeedbackState state,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Instant deliveredAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            String text,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether there is a text that the reader may not read")
            boolean textHidden,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<Comment> comments) {
        public OnWork {
            resultIds = List.copyOf(resultIds);
            comments = List.copyOf(comments);
        }
    }

    @Schema(name = "ReviewTraceFeedbackOnPracticePage")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record OnPracticePage(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            UUID id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<UUID> resultIds) {
        public OnPracticePage {
            resultIds = List.copyOf(resultIds);
        }
    }

    @Schema(name = "ReviewTraceComment")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Comment(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            FeedbackOfResults.Kind kind,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            FeedbackOfResults.CopyState state,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            Instant postedAt,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "The address of a comment that is on the work now")
            @Nullable
            String url) {}
}
