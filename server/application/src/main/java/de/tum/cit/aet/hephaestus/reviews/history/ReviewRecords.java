package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@NamedInterface(name = "run-records", propagate = false)
public class ReviewRecords {
    private final ReviewSummaryQueryService reviews;
    private final ReviewDetailQueryService details;
    private final ItemQuestions questions;
    private final FeedbackOfChecks feedback;
    private final CheckReaders readers;
    private final Counter feedbackFailures;

    public ReviewRecords(
            ReviewSummaryQueryService reviews,
            ReviewDetailQueryService details,
            ItemQuestions questions,
            FeedbackOfChecks feedback,
            CheckReaders readers,
            MeterRegistry meters) {
        this.reviews = reviews;
        this.details = details;
        this.questions = questions;
        this.feedback = feedback;
        this.readers = readers;
        this.feedbackFailures = meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "feedback");
    }

    @NamedInterface(name = "run-records", propagate = false)
    public record Header(ReviewAudience audience, ReviewStatus status, Instant day) {}

    public Header header(long workspace, UUID id) {
        var review = reviews.require(workspace, id);
        return new Header(review.getAudience(), review.getStatus(), ReviewContentStates.day(review.getCreatedAt()));
    }

    public ReviewDetailDTO detail(long workspace, UUID id, long reader) {
        return details.detailForRequester(workspace, id, reader);
    }

    public List<FeedbackOfChecks.Piece> feedback(long workspace, long reader, UUID review) {
        try {
            return readers.withQuotes(workspace, reader, access -> feedback.forStaff(workspace, review, access));
        } catch (RuntimeException failure) {
            feedbackFailures.increment();
            throw failure;
        }
    }

    public List<ItemReviews.Question> questions(long workspace, UUID id, long reader) {
        var review = reviews.requireShown(workspace, id, reader);
        if (review.getAudience() != ReviewAudience.OPERATIONAL) return List.of();
        return questions.of(workspace, review.getItemId(), Set.of(id));
    }
}
