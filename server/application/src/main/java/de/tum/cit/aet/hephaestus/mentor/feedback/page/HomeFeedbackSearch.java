package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService.HomeFeedbackClosedState;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService.HomeFeedbackPreviewDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Apply the filters only after the recipient's visibility and the lifetime of the card are known. */
public record HomeFeedbackSearch(
        @Nullable View view,
        @Nullable String workspace,
        @Nullable String practice,
        @Nullable Instant preparedSince,
        @Nullable String work,
        @Nullable Destination destination,
        @Nullable Response response,
        @Nullable Instant respondedSince,
        @Nullable UUID selected) {

    public enum View {
        OPEN,
        CLOSED,
        ALL
    }

    public enum Destination {
        ON_WORK,
        PRACTICE_PAGE
    }

    public enum Response {
        UNANSWERED,
        ADDRESSED,
        NOT_APPLICABLE,
        DISAGREE,
        HELPFUL,
        UNHELPFUL
    }

    public record HomeFeedbackPracticeDTO(
            @NonNull String slug, @NonNull String name) {}

    public record HomeFeedbackSummaryDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int open,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int closed,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int total,

            @NonNull List<HomeFeedbackPracticeDTO> practices,
            @NonNull List<ItemRefDTO> work,
            @Nullable HomeFeedbackPreviewDTO selected) {}

    private boolean matchesResponse(@Nullable FeedbackResponseDTO answer) {
        var resolution = answer == null ? null : answer.resolution();
        var rating = answer == null ? null : answer.usefulness();
        if (response == Response.UNANSWERED) {
            return resolution == null && respondedSince == null;
        }
        if (response == null && respondedSince == null) return true;
        if (answer == null) return false;
        return (resolution != null
                        && (response == null || response.name().equals(resolution.name()))
                        && recent(answer.answeredAt()))
                || (rating != null
                        && (response == null || response.name().equals(rating.name()))
                        && recent(answer.ratedAt()));
    }

    private boolean recent(@Nullable Instant at) {
        return respondedSince == null || (at != null && !at.isBefore(respondedSince));
    }

    /** One workspace in one read. Keep counts and choices for the first page, never the entire history. */
    final class Matches {
        private final boolean summarize;
        private final boolean inScope;
        private int open;
        private int closed;
        private int total;
        private @Nullable HomeFeedbackPreviewDTO direct;
        private final Map<String, HomeFeedbackPracticeDTO> practices = new LinkedHashMap<>();
        final Set<Long> itemIds = new LinkedHashSet<>();

        Matches(boolean firstPage, String slug) {
            summarize = firstPage && view != null;
            inScope = workspace == null || workspace.equals(slug);
        }

        boolean summarize() {
            return summarize;
        }

        boolean include(
                HomeFeedbackPreviewDTO card,
                Destination source,
                List<Long> evidence,
                @Nullable FeedbackResponseDTO answer) {
            if (summarize && !card.practiceSlug().isEmpty()) {
                practices.putIfAbsent(
                        card.practiceSlug(), new HomeFeedbackPracticeDTO(card.practiceSlug(), card.practice()));
            }
            if (!inScope) return false;
            if (summarize) itemIds.addAll(evidence);
            if (practice != null && !practice.equals(card.practiceSlug())) return false;
            if (card.id().equals(selected)) direct = card;
            if ((preparedSince != null && card.preparedAt().isBefore(preparedSince))
                    || (destination != null && destination != source)
                    || (work != null && evidence.stream().noneMatch(id -> work.equals(id.toString())))
                    || !matchesResponse(answer)) return false;
            boolean resolved = !card.open()
                    && card.closedState() != HomeFeedbackClosedState.WITHDRAWN
                    && card.closedState() != HomeFeedbackClosedState.COPY_ONLY;
            total++;
            if (card.open()) open++;
            if (resolved) closed++;
            return view == null || view == View.ALL || (view == View.OPEN ? card.open() : resolved);
        }

        HomeFeedbackSummaryDTO summary(List<ItemRefDTO> work) {
            return new HomeFeedbackSummaryDTO(open, closed, total, List.copyOf(practices.values()), work, direct);
        }
    }
}
