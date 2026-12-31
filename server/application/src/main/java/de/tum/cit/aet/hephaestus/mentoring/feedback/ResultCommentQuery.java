package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryPreview;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.result.ResultComment;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultCommentQuery implements ResultComment {
    private final ResultFeedbackRepository feedback;
    private final FeedbackVisibilityService visibility;
    private final FeedbackBasisRead basis;
    private final SummaryPreview preview;
    private final FeedbackQuotes quotes;

    @Override
    public Optional<Summary> summary(long workspaceId, long developerId, UUID reviewId, long itemId, UUID resultId) {
        return feedback.summary(workspaceId, developerId, reviewId, itemId, resultId)
                .filter(copy -> visibility
                        .withdrawnAt(workspaceId, List.of(copy.feedbackId()))
                        .isEmpty())
                .filter(copy -> basis.read(workspaceId, copy.feedbackId()).readable())
                .map(copy -> {
                    // The caller has opened this item for the reader. It has not asked about any other work.
                    var words = Objects.requireNonNull(
                            quotes.of(workspaceId, List.of(copy.feedbackId()), new OnlyItem(itemId))
                                    .get(copy.feedbackId()));
                    return new Summary(
                            preview.render(new SummaryComment(
                                    copy.copyId(),
                                    EvidenceReader.plain(words.shown(copy.body())),
                                    copy.copyId().toString(),
                                    null)),
                            copy.createdAt(),
                            copy.postedAt());
                })
                .filter(summary -> !summary.text().isBlank() && summary.text().length() <= 8192);
    }

    private record OnlyItem(long open) implements QuoteAccess {
        @Override
        public boolean mayOpen(@Nullable Long itemId) {
            return itemId != null && itemId == open;
        }

        @Override
        public @Nullable String link(@Nullable Long itemId) {
            return null;
        }
    }
}
