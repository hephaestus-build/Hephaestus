package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRunDetails;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.FollowedItemTraceDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepContents;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepsDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The steps of a review for staff, on the page and over MCP, and for the person whose work it reviews. This service
 * decides whether the reader reads the review, and whether its steps show and its work may be read now.
 *
 * <p>It has no transaction of its own, and it decides after it read the steps. If an access ends during the read,
 * nothing of them shows. For staff, the steps of a personal review are not read at all ({@link ReviewRunDetails}).
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewStepsService {
    private final ReviewSummaryQueryService reviews;
    private final ReviewContentStates contentStates;
    private final ReviewStepQuery steps;
    private final ResultSourceAuthorization sources;
    private final OwnItemTraceQueryService own;

    /** Every step. A trial that {@code readerAccountId} did not start reads as an unknown review. */
    public ReviewStepsDTO ofReview(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        var found = ReviewRunDetails.of(review, () -> steps.ofReview(workspaceId, reviewId));
        if (found == null) return new ReviewStepsDTO(reviewId, ReviewContentState.HIDDEN, List.of());
        var state = contentState(workspaceId, review);
        if (state != ReviewContentState.SHOWN) return new ReviewStepsDTO(reviewId, state, List.of());
        var open = mayOpen(workspaceId, review, found);
        return new ReviewStepsDTO(
                reviewId,
                state,
                found.stream().map(step -> row(step, contents(step, open))).toList());
    }

    /**
     * The steps of the current person's review, of the practices that their page of it shows. A review that this page
     * does not open is unknown. The person cannot open the contents of a step.
     */
    public ReviewStepsDTO ofOwnReview(long workspaceId, long itemId, UUID reviewId) {
        var shown = practicesWithSteps(own.followed(workspaceId, itemId, reviewId));
        var found = steps.ofPractices(workspaceId, reviewId, shown);
        boolean stillShown =
                practicesWithSteps(own.followed(workspaceId, itemId, reviewId)).containsAll(shown);
        return new ReviewStepsDTO(
                reviewId,
                ReviewContentState.SHOWN,
                stillShown
                        ? found.stream()
                                .map(step -> row(step, contents(step, Set.of())))
                                .toList()
                        : List.of());
    }

    /**
     * The page says that a withheld practice has no result, and it leaves out a result that the person may not read. The
     * steps can show that there was one, so they stay out too.
     */
    private static Set<String> practicesWithSteps(FollowedItemTraceDTO page) {
        boolean ended = page.live().status().isTerminal();
        var answered = page.results().stream().map(ResultListDTO::practiceSlug).collect(Collectors.toSet());
        return page.live().practices().stream()
                .filter(practice -> switch (practice.status()) {
                    case WITHHELD -> false;
                    case DONE -> !ended || answered.contains(practice.slug());
                    default -> true;
                })
                .map(ReviewLivePracticeDTO::slug)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** One step with its contents. A step of a review that the reader does not read is unknown. */
    public ReviewStepDetailDTO one(long workspaceId, UUID reviewId, UUID stepId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        var step = ReviewRunDetails.of(
                review, () -> steps.one(workspaceId, reviewId, stepId).orElse(null));
        if (step == null || contentState(workspaceId, review) != ReviewContentState.SHOWN) throw unknown(stepId);
        var contents = contents(step, mayOpen(workspaceId, review, List.of(step)));
        boolean stored = contents == ReviewStepContents.STORED;
        return new ReviewStepDetailDTO(
                row(step, contents),
                stored ? step.loopKey() : null,
                stored ? step.output() : null,
                stored ? step.error() : null);
    }

    private static EntityNotFoundException unknown(UUID stepId) {
        return new EntityNotFoundException("Review step", stepId.toString());
    }

    private ReviewContentState contentState(long workspaceId, Review review) {
        return Objects.requireNonNull(
                contentStates.forReader(workspaceId, List.of(review)).get(review.getId()));
    }

    /**
     * The jobs whose steps the reader may open. The contents can quote what the job copied, and they stay when a source
     * or a person of it stops to be readable.
     */
    private Set<UUID> mayOpen(long workspaceId, Review review, Collection<ReviewStepView> found) {
        var jobs = found.stream()
                .filter(step -> step.content() == ReviewStepView.Content.STORED)
                .map(ReviewStepView::jobId)
                .collect(Collectors.toSet());
        return sources.permitsJobs(
                workspaceId, review.getId(), review.getItemId(), jobs, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
    }

    private static ReviewStepContents contents(ReviewStepView step, Set<UUID> open) {
        return switch (step.content()) {
            case STORED -> open.contains(step.jobId()) ? ReviewStepContents.STORED : ReviewStepContents.UNAVAILABLE;
            case EXPIRED -> ReviewStepContents.EXPIRED;
            case NONE -> ReviewStepContents.NONE;
        };
    }

    private static ReviewStepDTO row(ReviewStepView step, ReviewStepContents contents) {
        var practice = step.practice();
        return new ReviewStepDTO(
                step.id(),
                step.jobId(),
                step.jobAttempt(),
                step.path(),
                step.parentPath(),
                step.name(),
                step.label(),
                step.kind(),
                practice == null ? null : new ReviewStepPracticeDTO(practice.slug(), practice.name()),
                step.state(),
                step.reason(),
                step.startedAt(),
                step.endedAt(),
                contents);
    }
}
