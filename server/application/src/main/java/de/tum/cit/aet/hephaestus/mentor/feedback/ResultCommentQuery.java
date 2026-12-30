package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryPreview;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultComment;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultCommentQuery implements ResultComment {
    private final ResultFeedbackRepository feedback;
    private final FeedbackVisibilityService visibility;
    private final FeedbackBasisRead basis;
    private final SummaryPreview preview;

    @Override
    public Optional<Summary> summary(long workspaceId, long developerId, UUID reviewId, long itemId, UUID resultId) {
        return feedback.summary(workspaceId, developerId, reviewId, itemId, resultId)
                .filter(copy -> visibility
                        .withdrawnAt(workspaceId, List.of(copy.feedbackId()))
                        .isEmpty())
                .filter(copy -> basis.read(workspaceId, copy.feedbackId()).readable())
                .map(copy -> new Summary(
                        preview.render(new SummaryComment(
                                copy.copyId(),
                                EvidenceReader.plain(copy.body()),
                                copy.copyId().toString(),
                                null)),
                        copy.createdAt(),
                        copy.postedAt()))
                .filter(summary -> !summary.text().isBlank() && summary.text().length() <= 8192);
    }
}
