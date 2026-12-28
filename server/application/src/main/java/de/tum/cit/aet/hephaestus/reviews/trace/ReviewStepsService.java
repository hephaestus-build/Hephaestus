package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowMetaDTO.PhaseDTO;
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
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDTO.ContentState;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.FailureDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.RefusedAnswerDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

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
    public ReviewCallsDTO ofReview(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        var found = ReviewRunDetails.of(review, () -> steps.ofReview(workspaceId, reviewId));
        if (found == null) return new ReviewCallsDTO(reviewId, ReviewContentState.HIDDEN, List.of(), List.of());
        var workflows = steps.workflows(workspaceId, reviewId, null);
        var state = contentState(workspaceId, review);
        if (state != ReviewContentState.SHOWN) return new ReviewCallsDTO(reviewId, state, List.of(), List.of());
        var open = mayOpen(workspaceId, review, found);
        return new ReviewCallsDTO(
                reviewId,
                state,
                found.stream().map(step -> row(step, contents(step, open))).toList(),
                workflows);
    }

    /**
     * The steps of the current person's review, of the practices that their page of it shows. A review that this page
     * does not open is unknown. The person cannot open the contents of a step.
     */
    public ReviewCallsDTO ofOwnReview(long workspaceId, long itemId, UUID reviewId) {
        var shown = practicesWithSteps(own.followed(workspaceId, itemId, reviewId));
        var found = steps.ofPractices(workspaceId, reviewId, shown);
        var workflows = steps.workflows(workspaceId, reviewId, shown);
        boolean stillShown =
                practicesWithSteps(own.followed(workspaceId, itemId, reviewId)).containsAll(shown);
        return new ReviewCallsDTO(
                reviewId,
                ReviewContentState.SHOWN,
                stillShown
                        ? found.stream()
                                .map(step -> row(step, contents(step, Set.of()), phase(step, workflows)))
                                .toList()
                        : List.of(),
                stillShown ? workflows : List.of());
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
    public ReviewCallDetailDTO one(long workspaceId, UUID reviewId, UUID stepId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        var step = ReviewRunDetails.of(
                review, () -> steps.one(workspaceId, reviewId, stepId).orElse(null));
        if (step == null || contentState(workspaceId, review) != ReviewContentState.SHOWN) throw unknown(stepId);
        var contents = contents(step, mayOpen(workspaceId, review, List.of(step)));
        var content = contents == ContentState.KEPT ? data(step) : JsonNodeFactory.instance.missingNode();
        var failure = content.path("failure");
        var reason = step.failureReason();
        return new ReviewCallDetailDTO(
                row(step, contents),
                content.get("answer"),
                content.path("refused")
                        .valueStream()
                        .map(entry -> new RefusedAnswerDTO(
                                entry.get("answer"), entry.path("reason").asString()))
                        .toList(),
                reason == null || failure.isMissingNode()
                        ? null
                        : new FailureDTO(
                                reason,
                                failure.path("message").asString(),
                                failure.path("at").asString(null)),
                content.path("log").valueStream().map(JsonNode::asString).toList());
    }

    private static EntityNotFoundException unknown(UUID stepId) {
        return new EntityNotFoundException("Review call", stepId.toString());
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
                .filter(step -> step.content() != null)
                .map(ReviewStepView::jobId)
                .collect(Collectors.toSet());
        return sources.permitsJobs(
                workspaceId, review.getId(), review.getItemId(), jobs, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
    }

    private static ContentState contents(ReviewStepView step, Set<UUID> open) {
        if (step.content() == null) return ContentState.DELETED;
        return open.contains(step.jobId()) ? ContentState.KEPT : ContentState.HIDDEN;
    }

    private static ReviewCallDTO row(ReviewStepView step, ContentState contents) {
        return row(
                step,
                contents,
                contents == ContentState.KEPT ? data(step).path("phase").asString(null) : null);
    }

    private static ReviewCallDTO row(ReviewStepView step, ContentState contents, @Nullable String phase) {
        var data = data(step);
        return new ReviewCallDTO(
                step.id(),
                step.parentId(),
                step.kind(),
                step.practiceSlug(),
                phase,
                contents == ContentState.KEPT ? data.path("label").asString(null) : null,
                step.state(),
                step.model(),
                step.startedAt(),
                step.endedAt(),
                step.inputTokens(),
                step.outputTokens(),
                step.failureReason(),
                contents);
    }

    private static @Nullable String phase(ReviewStepView step, List<ReviewCallsDTO.WorkflowDTO> workflows) {
        String stored = data(step).path("phase").asString(null);
        if (stored == null) return null;
        return workflows.stream()
                .filter(workflow ->
                        workflow.practiceSlug() == null || Objects.equals(workflow.practiceSlug(), step.practiceSlug()))
                .flatMap(workflow -> workflow.meta().phases().stream())
                .map(PhaseDTO::title)
                .filter(stored::equals)
                .findFirst()
                .orElse(null);
    }

    private static JsonNode data(ReviewStepView step) {
        var content = step.content();
        return content == null ? JsonNodeFactory.instance.missingNode() : content;
    }
}
