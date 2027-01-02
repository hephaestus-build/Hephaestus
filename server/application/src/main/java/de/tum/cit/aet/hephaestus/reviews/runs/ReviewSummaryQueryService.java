package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.models.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelNames;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewCheckCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewProgressDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewWorkflowDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewSummaryQueryService {
    private final ReviewRepository reviews;
    private final RunModelNames modelNames;
    private final SavedTrialInputs saved;
    private final WorkReadAccess access;
    private final ReviewPracticeSummaries practiceSummaries;
    private final ReviewWorkflowNames workflowNames;
    private final ReviewWorkflows reviewWorkflows;
    private final ReviewRuntimeQuery runtime;
    private final JsonMapper json;
    private final ReviewProgressService progressService;
    private final ReviewReferences pageReferences;
    private final ReviewFeedbackCounts feedbackCounts;
    private final FeedbackOfChecks decisions;
    private final PlatformTransactionManager transactions;

    public Review require(long ws, UUID id) {
        return reviews.findByIdAndWorkspaceId(id, ws)
                .orElseThrow(() -> new EntityNotFoundException("Review", id.toString()));
    }

    /** The review, if the shared pages show its content. A board review reads as unknown, as one of another workspace. */
    public Review requireShown(long ws, UUID id, long accountId) {
        var review = requireForTrialReader(ws, id, accountId);
        if (!BoardReviews.shown(review)) throw new EntityNotFoundException("Review", id.toString());
        return review;
    }

    /**
     * A trial quotes the work it read, so another admin reads it only with access to that repository. A saved trial
     * stays with the owner of its case, while the case is available.
     */
    public Review requireForTrialReader(long ws, UUID id, long accountId) {
        var review = require(ws, id);
        boolean readable = review.isSavedTrial()
                ? !review.isTrialOfAnother(accountId) && saved.available(review)
                : access.permitsInHistory(review, accountId);
        if (!readable) throw new EntityNotFoundException("Review", id.toString());
        return review;
    }

    /**
     * The reviews that {@code filter} selects, newest first unless it sorts otherwise. Their runs are counted after the
     * snapshot ended, because that count takes a connection of its own.
     */
    @Transactional(propagation = Propagation.SUPPORTS)
    public Page<ReviewSummaryDTO> list(long workspaceId, ReviewFilterParams filter, Pageable page) {
        var snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setTimeout(PageReadSnapshot.TIMEOUT_SECONDS);
        var found = Objects.requireNonNull(snapshot.execute(ignored -> {
            var selected = reviews.search(workspaceId, filter, page);
            var summaries = summaries(workspaceId, selected.getContent());
            return selected.map(
                    review -> new Uncounted(review.getId(), Objects.requireNonNull(summaries.get(review.getId()))));
        }));
        var jobs = runtime.jobCounts(
                workspaceId, found.stream().map(Uncounted::review).toList());
        return found.map(summary -> summary.with().apply(jobs.getOrDefault(summary.review(), Map.of())));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public long count(long workspaceId, ReviewFilterParams filter) {
        return reviews.countMatching(workspaceId, filter);
    }

    /** The caller admitted the review on the reader's own practice page. */
    public ReviewRefDTO ownRef(Review review) {
        return ref(
                review,
                item(review),
                decisions(review.getWorkspaceId(), List.of(review), true).get(review.getId()));
    }

    private Map<UUID, FeedbackAfterReviewDTO> decisions(long workspaceId, Collection<Review> page, boolean own) {
        var ids = page.stream()
                .filter(BoardReviews::shown)
                .filter(review -> review.getKind() == ReviewKind.ITEM
                        && review.getOrigin() != ReviewOrigin.TRIAL
                        && review.getStatus().isTerminal())
                .map(Review::getId)
                .toList();
        return decisions.afterReviews(workspaceId, ids, own);
    }

    /** Each review's reference, keyed by review id, with the reviewed work of all of them read at once. */
    public Map<UUID, ReviewRefDTO> refs(long workspaceId, Collection<Review> reviews, boolean own) {
        var outcomes = decisions(workspaceId, reviews, own);
        var items = pageReferences.items(
                workspaceId, reviews.stream().map(Review::getItemId).distinct().toList());
        Map<UUID, ReviewRefDTO> refs = new LinkedHashMap<>();
        reviews.forEach(review -> refs.put(
                review.getId(),
                ref(review, Objects.requireNonNull(items.get(review.getItemId())), outcomes.get(review.getId()))));
        return refs;
    }

    private static ReviewRefDTO ref(Review review, ItemRefDTO item, @Nullable FeedbackAfterReviewDTO outcome) {
        return new ReviewRefDTO(
                review.getId(),
                review.getKind(),
                item,
                review.getItemVersion(),
                review.getOrigin(),
                review.getStatus(),
                review.getCreatedAt(),
                review.getCompletedAt(),
                outcome);
    }

    @Transactional(propagation = Propagation.SUPPORTS)
    public ReviewDTO view(long ws, UUID id) {
        var jobs = runtime.jobCounts(ws, List.of(id)).getOrDefault(id, Map.of());
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        var summary = read.execute(ignored -> summary(require(ws, id), jobs));
        return json.convertValue(summary, ReviewDTO.class);
    }

    /** The runs of a review by status. It takes a connection of its own, so call it outside a transaction. */
    @Transactional(propagation = Propagation.SUPPORTS)
    public Map<ReviewJobStatus, Long> jobCounts(long ws, UUID id) {
        return runtime.jobCounts(ws, List.of(id)).getOrDefault(id, Map.of());
    }

    public ReviewSummaryDTO summary(Review review, Map<ReviewJobStatus, Long> jobs) {
        return Objects.requireNonNull(
                        summaries(review.getWorkspaceId(), List.of(review)).get(review.getId()))
                .apply(jobs);
    }

    /** A summary that only lacks the counts of the review's runs. */
    private record Uncounted(UUID review, Function<Map<ReviewJobStatus, Long>, ReviewSummaryDTO> with) {}

    /**
     * Each review's summary, keyed by review id, with shared reads for each integration and model however many
     * reviews and practices the page holds. It still needs the counts of the review's runs.
     */
    private Map<UUID, Function<Map<ReviewJobStatus, Long>, ReviewSummaryDTO>> summaries(long ws, List<Review> page) {
        if (page.isEmpty()) return Map.of();
        var reads = new SummaryReads(ws, page);
        Map<UUID, Function<Map<ReviewJobStatus, Long>, ReviewSummaryDTO>> summaries = new LinkedHashMap<>();
        Map<FrozenModel, String> recordedNames = new HashMap<>();
        for (var review : page) {
            var rows = reads.practices.assigned(review);
            var model = Stream.concat(
                            rows.stream().map(ReviewPractice::getMethod), Stream.of(reads.methods.get(review.getId())))
                    .filter(Objects::nonNull)
                    .flatMap(m -> m.models().stream())
                    .filter(m -> m.slot().equals(PracticeModelPurpose.REVIEW_AGENT.slot()) && m.model() != null)
                    .map(m -> Objects.requireNonNull(m.model()))
                    .findFirst()
                    .orElse(null);
            var eventId = review.getEventId();
            var event = eventId == null ? null : reads.refs.events().get(eventId);
            var practices = reads.practices.summaries(review, practiceId -> reads.checkCounts(review, practiceId));
            var state = ReviewContentStates.of(review);
            boolean shown = state == ReviewContentState.SHOWN;
            // A hidden review's times are its UTC days, and it names no batch, whose other reviews show their own
            // times (ADR 0125 decision 14).
            boolean hidden = !shown;
            var item = Objects.requireNonNull(reads.refs.items().get(review.getItemId()));
            var feedback = shown
                    ? ReviewFeedbackCountsDTO.from(reads.feedback.get(review.getId()))
                    : ReviewFeedbackCountsDTO.NONE;
            var checks = shown ? reads.checkCounts(review, null) : null;
            var modelName = shown && model != null
                    ? recordedNames.computeIfAbsent(
                            model, key -> modelNames.recordedModelName(ws, key.modelId(), key.providerModelId()))
                    : null;
            summaries.put(
                    review.getId(),
                    jobs -> new ReviewSummaryDTO(
                            review.getId(),
                            state,
                            review.getKind(),
                            shown ? item : ReviewContentStates.withheld(item),
                            shown ? review.getItemVersion() : null,
                            review.getOrigin(),
                            review.getStatus(),
                            hidden ? ReviewContentStates.day(review.getCreatedAt()) : review.getCreatedAt(),
                            hidden ? ReviewContentStates.dayOrNull(review.getCompletedAt()) : review.getCompletedAt(),
                            hidden ? ReviewContentStates.dayOrNull(review.getSealedAt()) : review.getSealedAt(),
                            shown ? event : null,
                            hidden ? null : review.getBatchId(),
                            hidden ? ReviewContentStates.day(review.getOrderedAt()) : review.getOrderedAt(),
                            review.getStopReason(),
                            shown ? reads.workflows.getOrDefault(review.getId(), List.of()) : List.of(),
                            shown ? practices : List.of(),
                            checks,
                            feedback,
                            shown ? reads.outcomes.get(review.getId()) : null,
                            Math.toIntExact(jobs.values().stream()
                                    .mapToLong(Long::longValue)
                                    .sum()),
                            Math.toIntExact(jobs.getOrDefault(ReviewJobStatus.QUEUED, 0L)
                                    + jobs.getOrDefault(ReviewJobStatus.RUNNING, 0L)),
                            modelName,
                            reads.progress.get(review.getId()),
                            review.getVersionKind(),
                            review.getAudience()));
        }
        return summaries;
    }

    /** Everything a page of summaries reads, each kind of fact in one query for all of its reviews. */
    private final class SummaryReads {
        final ReviewPracticeSummaries.Reads practices;
        final Map<UUID, Map<Long, ReviewRepository.CheckCounts>> checks = new HashMap<>();
        final Map<UUID, ReviewFeedbackCounts.Counts> feedback;
        final Map<UUID, FeedbackAfterReviewDTO> outcomes;
        final ReviewReferences.PageRefs refs;
        final Map<UUID, ReviewProgressDTO> progress;
        final Map<UUID, List<ReviewWorkflowDTO>> workflows;
        final Map<UUID, ReviewMethod> methods;

        SummaryReads(long ws, List<Review> page) {
            var ids = page.stream().map(Review::getId).toList();
            progress = progressService.progress(
                    ws, page.stream().collect(Collectors.toMap(Review::getId, Review::getStatus)));
            reviews.itemCheckCounts(ws, ids).forEach(this::addChecks);
            outcomes = decisions(ws, page, false);
            feedback = feedbackCounts.byReview(ws, ids);
            refs = pageReferences.read(ws, page);
            practices = practiceSummaries.read(ws, ids);
            workflows = workflowNames.of(ws, ids, false);
            methods = reviewWorkflows.methodsWithModel(ws, ids);
        }

        private void addChecks(ReviewRepository.PracticeCheckCounts row) {
            checks.computeIfAbsent(row.getReviewId(), ignored -> new HashMap<>())
                    .put(row.getPracticeId(), row);
        }

        /**
         * The review's check counts, of one practice or, with {@code practiceId} null, of all of them. Null for a
         * personal review, whose checks staff do not read: zeros would say that it recorded none.
         */
        @Nullable
        ReviewCheckCountsDTO checkCounts(Review review, @Nullable Long practiceId) {
            if (review.getAudience() != ReviewAudience.OPERATIONAL) return null;
            var byPractice = checks.getOrDefault(review.getId(), Map.of());
            var rows = practiceId == null
                    ? byPractice.values()
                    : Optional.ofNullable(byPractice.get(practiceId)).stream().toList();
            return new ReviewCheckCountsDTO(
                    Math.toIntExact(rows.stream()
                            .mapToLong(ReviewRepository.CheckCounts::getMet)
                            .sum()),
                    Math.toIntExact(rows.stream()
                            .mapToLong(ReviewRepository.CheckCounts::getNotMet)
                            .sum()),
                    Math.toIntExact(rows.stream()
                            .mapToLong(ReviewRepository.CheckCounts::getDoesNotApply)
                            .sum()),
                    Math.toIntExact(rows.stream()
                            .mapToLong(ReviewRepository.CheckCounts::getCouldNotDetermine)
                            .sum()));
        }
    }

    public ItemRefDTO item(Review r) {
        return Objects.requireNonNull(
                pageReferences.items(r.getWorkspaceId(), List.of(r.getItemId())).get(r.getItemId()));
    }

    @NamedInterface(name = "run-records", propagate = false)
    public record Assignment(
            @Nullable Long versionId,
            @Nullable String reason,
            @Nullable ReviewCheckCountsDTO checks) {
        public static Assignment of(ReviewPractice row, @Nullable String refusal, @Nullable List<ReviewCheck> checks) {
            return new Assignment(
                    row.getPracticeVersionId(), row.shownReason(refusal), checks == null ? null : counts(checks));
        }
    }

    @NamedInterface(name = "run-records", propagate = false)
    public record ItemReview(ReviewRefDTO review, Map<Long, Assignment> assignments) {}

    public List<ItemReview> forItem(
            long workspace, List<Review> history, Map<UUID, Map<Long, Assignment>> assignments) {
        var refs = refs(workspace, history, false);
        return history.stream()
                .map(row -> new ItemReview(
                        Objects.requireNonNull(refs.get(row.getId())),
                        Map.copyOf(assignments.getOrDefault(row.getId(), Map.of()))))
                .toList();
    }

    public static ReviewCheckCountsDTO counts(Collection<ReviewCheck> rows) {
        var c = new EnumMap<CheckOutcome, Integer>(CheckOutcome.class);
        rows.forEach(r -> c.merge(r.getOutcome(), 1, Integer::sum));
        return new ReviewCheckCountsDTO(
                c.getOrDefault(CheckOutcome.MET, 0),
                c.getOrDefault(CheckOutcome.NOT_MET, 0),
                c.getOrDefault(CheckOutcome.DOES_NOT_APPLY, 0),
                c.getOrDefault(CheckOutcome.COULD_NOT_DETERMINE, 0));
    }
}
