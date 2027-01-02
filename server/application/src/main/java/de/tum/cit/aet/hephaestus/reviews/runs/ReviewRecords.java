package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.ReviewCheckQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto.ReviewCheckDTO;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
@ConditionalOnServerRole
@NamedInterface(name = "run-records", propagate = false)
public class ReviewRecords {
    static final int CHECK_LIMIT = 200;
    private final ReviewSummaryQueryService reviews;
    private final ReviewDetailQueryService details;
    private final ReviewCheckQueryService checks;
    private final CheckRepository checkRows;
    private final CheckEvidenceQuery evidence;
    private final FeedbackOfChecks feedback;
    private final CheckReaders readers;
    private final Counter feedbackFailures;

    public ReviewRecords(
            ReviewSummaryQueryService reviews,
            ReviewDetailQueryService details,
            ReviewCheckQueryService checks,
            CheckRepository checkRows,
            CheckEvidenceQuery evidence,
            FeedbackOfChecks feedback,
            CheckReaders readers,
            MeterRegistry meters) {
        this.reviews = reviews;
        this.details = details;
        this.checks = checks;
        this.checkRows = checkRows;
        this.evidence = evidence;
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

    public List<FeedbackOfChecks.Piece> feedback(long workspace, long reader, List<UUID> shown) {
        try {
            return readers.withQuotes(workspace, reader, access -> feedback.forStaff(workspace, shown, access));
        } catch (RuntimeException failure) {
            feedbackFailures.increment();
            throw failure;
        }
    }

    @NamedInterface(name = "run-records", propagate = false)
    public record Results(Page<ReviewCheckDTO> page, Map<UUID, List<JsonNode>> citations) {}

    public Results results(long workspaceId, UUID reviewId) {
        var ofReview =
                new CheckQueryFilter(reviewId, null, null, null, null, null, null, null, null, null, null, null, null);
        var page = checks.list(workspaceId, ofReview, CheckSort.ACTIONABILITY, PageRequest.ofSize(CHECK_LIMIT));
        var open = page.getContent().stream()
                .filter(check -> !check.withheld())
                .map(ReviewCheckDTO::id)
                .toList();
        List<ReviewCheck> cited = open.isEmpty() ? List.of() : checkRows.findByWorkspaceIdAndIdIn(workspaceId, open);
        // A check of migrated history can leave a source unnamed. Then CheckPresentation withholds its evidence.
        Map<UUID, List<JsonNode>> citations = evidence.citations(
                workspaceId,
                cited.stream().filter(row -> row.sourceKinds() != null).toList());
        return new Results(page, citations);
    }
}
