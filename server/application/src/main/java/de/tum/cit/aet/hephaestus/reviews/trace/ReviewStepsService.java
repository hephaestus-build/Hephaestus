package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRunDetails;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFailuresDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFailuresDTO.FailedStepDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepContent;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.FollowedItemTraceDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDTO.ContentState;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.AgentFactsDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.AskedDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.FactsDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.FailureDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.LogLineDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.PartDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.PlaceDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.ReadSourceDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.RefusedAnswerDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDetailDTO.ToolCallDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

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
    private final ReviewStepQuery steps;
    private final ReviewItemRepository people;
    private final ResultSourceAuthorization sources;
    private final OwnItemTraceQueryService own;
    private final SavedTrialInputs inputs;

    /** The caller has admitted the reader to the detail and checked workspace admin membership. */
    public Map<Long, ReviewFailuresDTO> failures(Review review, long accountId) {
        if (ReviewContentStates.of(review) != ReviewContentState.SHOWN
                || !reviews.readableByTrialReader(review, accountId)) return Map.of();
        long ws = review.getWorkspaceId();
        var found = ReviewRunDetails.of(review, () -> steps.failures(ws, review.getId()));
        if (found == null || found.isEmpty()) return Map.of();
        var open = mayOpen(
                ws,
                review,
                found.stream()
                        .filter(ReviewStepQuery.Failure::getKept)
                        .map(ReviewStepQuery.Failure::getJobId)
                        .collect(Collectors.toSet()));
        var byPractice = found.stream().collect(Collectors.groupingBy(ReviewStepQuery.Failure::getPracticeId));
        var failures = new HashMap<Long, ReviewFailuresDTO>();
        byPractice.forEach((practice, rows) -> failures.put(
                practice,
                new ReviewFailuresDTO(
                        rows.getFirst().getTotal(),
                        rows.stream().map(row -> failedStep(row, open)).toList())));
        return failures;
    }

    private static FailedStepDTO failedStep(ReviewStepQuery.Failure row, Set<UUID> open) {
        var state = contents(row.getKept(), row.getJobId(), open);
        return new FailedStepDTO(
                row.getId(),
                ReviewStepView.FailureReason.valueOf(row.getReason()),
                row.getItems(),
                state,
                state == ContentState.KEPT ? row.getMessage() : null,
                state == ContentState.KEPT ? row.getPlace() : null);
    }

    /** Every step. A trial the reader cannot read appears as an unknown review. */
    public ReviewCallsDTO ofReview(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        var state = ReviewContentStates.of(review);
        if (state != ReviewContentState.SHOWN) return new ReviewCallsDTO(reviewId, state, List.of(), List.of());
        var found = ReviewRunDetails.of(review, () -> steps.ofReview(workspaceId, reviewId));
        if (found == null) return new ReviewCallsDTO(reviewId, ReviewContentState.HIDDEN, List.of(), List.of());
        var workflows = steps.workflows(workspaceId, reviewId, null);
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
        // A call can be about each person of the review, and a person reads only what is about them.
        if (people.multiplePeople(workspaceId, reviewId))
            return new ReviewCallsDTO(reviewId, ReviewContentState.HIDDEN, List.of(), List.of());
        var found = steps.ofPractices(workspaceId, reviewId, shown);
        var workflows = steps.workflows(workspaceId, reviewId, shown);
        boolean stillShown =
                practicesWithSteps(own.followed(workspaceId, itemId, reviewId)).containsAll(shown);
        return new ReviewCallsDTO(
                reviewId,
                ReviewContentState.SHOWN,
                stillShown
                        ? found.stream()
                                .map(step -> row(step, contents(step, Set.of())))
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

    /** A citation can name only a call that this admin can open for the practice. */
    public List<ReviewStepQuery.CitationCall> citationCalls(
            long workspaceId, UUID reviewId, UUID resultId, String practiceSlug, long accountId) {
        var links = steps.citationCalls(workspaceId, resultId);
        if (links.isEmpty()) return List.of();
        var readable = ofReview(workspaceId, reviewId, accountId).calls().stream()
                .filter(call -> call.contentState() == ContentState.KEPT
                        && call.practiceSlugs().contains(practiceSlug))
                .map(ReviewCallDTO::id)
                .collect(Collectors.toSet());
        return links.stream().filter(link -> readable.contains(link.callId())).toList();
    }

    /** One step with its contents. A step of a review that the reader does not read is unknown. */
    public ReviewCallDetailDTO one(long workspaceId, UUID reviewId, UUID stepId, long readerAccountId) {
        var review = reviews.requireForTrialReader(workspaceId, reviewId, readerAccountId);
        if (ReviewContentStates.of(review) != ReviewContentState.SHOWN) throw unknown(stepId);
        var step = ReviewRunDetails.of(
                review, () -> steps.one(workspaceId, reviewId, stepId).orElse(null));
        if (step == null) throw unknown(stepId);
        var contents = contents(step, mayOpen(workspaceId, review, List.of(step)));
        var content = contents == ContentState.KEPT
                ? visiblePlaces(workspaceId, step)
                : JsonNodeFactory.instance.missingNode();
        var failure = content.path("failure");
        var reason = step.failureReason();
        var asked = content.path("asked");
        return new ReviewCallDetailDTO(
                row(step, contents),
                asked.isObject()
                        ? new AskedDTO(
                                asked.path("prompt").asString(null),
                                asked.get("data"),
                                asked.path("parts")
                                        .valueStream()
                                        .map(part -> new PartDTO(
                                                part.path("title").asString(),
                                                strings(part.path("sources")),
                                                strings(part.path("paths")),
                                                part.path("characters").asLong()))
                                        .toList(),
                                asked.path("truncated").asBoolean(),
                                asked.path("workflow").asString(null),
                                strings(asked.path("practices")),
                                strings(asked.path("people")),
                                asked.get("args"))
                        : null,
                content.path("did")
                        .valueStream()
                        .map(tool -> new ToolCallDTO(
                                tool.path("at").asLong(),
                                tool.path("tool").asString(),
                                tool.path("on").asString(),
                                tool.path("failed").asBoolean() ? Boolean.TRUE : null))
                        .toList(),
                content.get("answer"),
                content.path("places")
                        .valueStream()
                        .map(place -> new PlaceDTO(
                                place.path("path").asString(),
                                place.path("line").asInt(),
                                place.path("endLine").asInt(),
                                place.path("quote").asString(),
                                place.path("source").asString(),
                                place.path("label").asString(null),
                                place.path("change").asString(null),
                                place.path("by").asString(null),
                                origin(place)))
                        .toList(),
                content.path("refused")
                        .valueStream()
                        .map(entry -> new RefusedAnswerDTO(
                                entry.path("at").asLong(),
                                entry.get("answer"),
                                entry.path("reason").asString()))
                        .toList(),
                reason == null || failure.isMissingNode()
                        ? null
                        : new FailureDTO(
                                reason,
                                failure.path("message").asString(),
                                failure.path("at").asString(null)),
                content.path("log")
                        .valueStream()
                        .map(line -> new LogLineDTO(
                                line.path("at").asLong(), line.path("text").asString()))
                        .toList(),
                facts(content.path("facts")));
    }

    private static @Nullable FactsDTO facts(JsonNode facts) {
        if (!facts.isObject()) return null;
        var agents = facts.path("agents");
        return new FactsDTO(
                facts.path("read")
                        .valueStream()
                        .map(source -> new ReadSourceDTO(
                                source.path("source").asString(),
                                source.path("read").asLong(),
                                source.path("of").asLong(),
                                strings(source.path("missed"))))
                        .toList(),
                new AgentFactsDTO(
                        agents.path("asked").asLong(), agents.path("failed").asLong()),
                strings(facts.path("notCaptured")));
    }

    private JsonNode visiblePlaces(long workspaceId, ReviewStepView step) {
        var kept = data(step).deepCopy();
        var places = new ArrayList<ObjectNode>();
        collectOrigins(kept.path("answer"), places);
        collectOrigins(kept.path("places"), places);
        collectOrigins(kept.path("refused"), places);
        Set<UUID> candidates = new HashSet<>();
        for (var place : places) {
            var id = origin(place);
            if (id != null) candidates.add(id);
        }
        var visible = steps.visibleOrigins(workspaceId, step.id(), candidates);
        for (var place : places) {
            var id = origin(place);
            if (id == null || !visible.contains(id)) place.remove("call");
        }
        return kept;
    }

    private static void collectOrigins(JsonNode value, List<ObjectNode> places) {
        if (value instanceof ObjectNode object && object.has("call") && ReviewStepContent.isEvidence(object))
            places.add(object);
        else if (value.isArray() || value.isObject()) value.forEach(child -> collectOrigins(child, places));
    }

    private static @Nullable UUID origin(JsonNode place) {
        try {
            return UUID.fromString(place.path("call").asString(""));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static List<String> strings(JsonNode list) {
        return list.valueStream().map(JsonNode::asString).toList();
    }

    private static EntityNotFoundException unknown(UUID stepId) {
        return new EntityNotFoundException("Review call", stepId.toString());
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
        return mayOpen(workspaceId, review, jobs);
    }

    private Set<UUID> mayOpen(long workspaceId, Review review, Set<UUID> jobs) {
        if (jobs.isEmpty() || inputs.withholdsLiveCopy(review)) return Set.of();
        return sources.permitsJobs(
                workspaceId, review.getId(), review.getItemId(), jobs, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
    }

    private static ContentState contents(ReviewStepView step, Set<UUID> open) {
        return contents(step.content() != null, step.jobId(), open);
    }

    private static ContentState contents(boolean kept, UUID jobId, Set<UUID> open) {
        if (!kept) return ContentState.DELETED;
        return open.contains(jobId) ? ContentState.KEPT : ContentState.HIDDEN;
    }

    private static ReviewCallDTO row(ReviewStepView step, ContentState contents) {
        boolean open = contents == ContentState.KEPT;
        return new ReviewCallDTO(
                step.id(),
                open ? step.key() : null,
                step.parentId(),
                open ? step.attempt() : null,
                step.kind(),
                step.practiceSlugs(),
                step.phase(),
                open ? data(step).path("label").asString(null) : null,
                step.state(),
                step.model(),
                open ? step.modelName() : null,
                step.effort(),
                step.askedAt(),
                step.startedAt(),
                step.endedAt(),
                open ? step.modelCalls() : null,
                open ? step.inputTokens() : null,
                open ? step.cachedTokens() : null,
                open ? step.outputTokens() : null,
                open ? step.cost() : null,
                open ? step.refusedAnswers() : null,
                step.failureReason(),
                contents);
    }

    private static JsonNode data(ReviewStepView step) {
        var content = step.content();
        return content == null ? JsonNodeFactory.instance.missingNode() : content;
    }
}
