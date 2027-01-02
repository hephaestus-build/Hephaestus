package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ReviewClosureTest {
    private final ReviewEnded ended = mock(ReviewEnded.class);
    private final WorkReads reads = mock(WorkReads.class);
    private final ReviewClosure closure = new ReviewClosure(
            mock(ReviewItemRepository.class),
            mock(ReviewPracticeRepository.class),
            mock(ReviewOutcomeMeters.class),
            mock(ApplicationEventPublisher.class),
            mock(ProductItemQuery.class),
            mock(ReviewFollowUp.class),
            mock(OffPracticeMilestones.class),
            ended,
            mock(CheckRepository.class),
            reads);

    @Test
    void shouldNameTheItemAndTheCommentThatAskedForTheReviewThatEnds() {
        var checks = JsonMapper.shared().createObjectNode();
        checks.putObject(Review.COMMENT_ANSWER)
                .put("kind", "GITHUB")
                .put("commentId", 81)
                .put("thread", "issue:81");
        var review = Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(7)
                .itemId(9)
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .audience(ReviewAudience.PERSONAL)
                .status(ReviewStatus.RUNNING)
                .checks(checks)
                .build();

        closure.close(review, ReviewStatus.COMPLETE, null, Instant.EPOCH, true);

        verify(reads).endTrace(7, review.getId());
        var end = ArgumentCaptor.forClass(ReviewEnded.End.class);
        verify(ended).reviewEnded(end.capture());
        assertThat(end.getValue().itemId()).isEqualTo(9);
        assertThat(end.getValue().comment())
                .isEqualTo(new ReviewRequest.CommentAnswer(IntegrationKind.GITHUB, 81, "issue:81"));
    }
}
