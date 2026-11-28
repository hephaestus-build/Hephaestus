package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewAudienceDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewChangeDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewCoverageDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewJobDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewProgressDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewResultCountsDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewRuntimeDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewSetupRefDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewUsageAttemptDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewUsageDTO;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.practices.review.report.FrozenScanReport;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeScriptRunDTO;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewScriptQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import java.util.Collection;
import java.util.Comparator;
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
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewSummaryQueryService {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final PracticeRepository practices;
    private final PracticeDrafts drafts;
    private final PracticeVersionRepository versions;
    private final ProductReferenceQuery references;
    private final ReviewRuntimeQuery runtime;
    private final ReviewScriptQuery scripts;
    private final ReviewItemRepository members;
    private final JsonMapper json;
    private final ReviewProgressService progressService;
    private final ReviewReferences pageReferences;

    public Review require(long ws, UUID id) {
        return reviews.findByIdAndWorkspaceId(id, ws)
                .orElseThrow(() -> new EntityNotFoundException("Review", id.toString()));
    }

    /** The review, if today's routes show its content; a team review reads as unknown, as one of another workspace. */
    public Review requireShown(long ws, UUID id) {
        var review = require(ws, id);
        if (!TeamAudience.shown(review)) throw new EntityNotFoundException("Review", id.toString());
        return review;
    }

    public Page<ReviewSummaryDTO> list(long workspaceId, ReviewFilterParams filter, Pageable page) {
        return list(workspaceId, filter, null, page);
    }

    /**
     * The reviews that {@code filter} selects, newest first unless it sorts otherwise.
     *
     * @param setupId the review setup whose history to list (ADR 0167 decision 4), or null for every review
     */
    public Page<ReviewSummaryDTO> list(
            long workspaceId, ReviewFilterParams filter, @Nullable UUID setupId, Pageable page) {
        var found = reviews.search(workspaceId, filter, setupId, page);
        var summaries = summaries(workspaceId, found.getContent());
        return found.map(review -> Objects.requireNonNull(summaries.get(review.getId())));
    }

    public ReviewRefDTO ref(Review review) {
        return ref(review, item(review));
    }

    /** Each review's reference, keyed by review id, with the reviewed work of all of them read at once. */
    public Map<UUID, ReviewRefDTO> refs(long workspaceId, Collection<Review> reviews) {
        var items = references.items(
                workspaceId, reviews.stream().map(Review::getItemId).distinct().toList());
        Map<UUID, ReviewRefDTO> refs = new LinkedHashMap<>();
        reviews.forEach(review ->
                refs.put(review.getId(), ref(review, Objects.requireNonNull(items.get(review.getItemId())))));
        return refs;
    }

    private static ReviewRefDTO ref(Review review, ItemRefDTO item) {
        return new ReviewRefDTO(
                review.getId(),
                review.getKind(),
                item,
                review.getItemVersion(),
                review.getOrigin(),
                review.getStatus(),
                review.getCreatedAt(),
                review.getCompletedAt());
    }

    public ReviewDTO view(long ws, UUID id) {
        return json.convertValue(summary(require(ws, id)), ReviewDTO.class);
    }

    public ReviewSummaryDTO summary(Review review) {
        return Objects.requireNonNull(
                summaries(review.getWorkspaceId(), List.of(review)).get(review.getId()));
    }

    /**
     * Each review's summary, keyed by review id, read in a fixed number of statements per integration however many
     * reviews and practices the page holds.
     */
    public Map<UUID, ReviewSummaryDTO> summaries(long ws, List<Review> page) {
        if (page.isEmpty()) return Map.of();
        var reads = new SummaryReads(ws, page);
        Map<UUID, ReviewSummaryDTO> summaries = new LinkedHashMap<>();
        for (var review : page) {
            var jobs = reads.jobCounts.getOrDefault(review.getId(), Map.of());
            var rows = reads.assignmentsByReview.getOrDefault(review.getId(), List.of());
            var model = rows.stream()
                    .map(ReviewPractice::getMethod)
                    .filter(Objects::nonNull)
                    .flatMap(m -> m.models().stream())
                    .filter(m -> m.slot().equals("review") && m.model() != null)
                    .map(m -> Objects.requireNonNull(m.model()).modelId())
                    .findFirst()
                    .orElse(null);
            var eventId = review.getEventId();
            var event = eventId == null ? null : reads.refs.events().get(eventId);
            var practices = practices(review, rows, reads);
            var state = Objects.requireNonNull(reads.refs.states().get(review.getId()));
            boolean shown = state == ReviewContentState.SHOWN;
            var item = Objects.requireNonNull(reads.refs.items().get(review.getItemId()));
            summaries.put(
                    review.getId(),
                    new ReviewSummaryDTO(
                            review.getId(),
                            state,
                            review.getKind(),
                            shown ? item : ReviewContentStates.withheld(item),
                            shown ? review.getItemVersion() : null,
                            review.getOrigin(),
                            review.getStatus(),
                            review.getCreatedAt(),
                            review.getCompletedAt(),
                            shown ? event : null,
                            review.getBatchId(),
                            review.getOrderedAt(),
                            review.getStopReason(),
                            shown ? practices : List.of(),
                            shown ? reads.resultCounts(review.getId(), null) : null,
                            ReviewFeedbackCountsDTO.from(reads.feedback.getOrDefault(review.getId(), Map.of())),
                            Math.toIntExact(jobs.values().stream()
                                    .mapToLong(Long::longValue)
                                    .sum()),
                            Math.toIntExact(jobs.getOrDefault(ReviewJobStatus.QUEUED, 0L)
                                    + jobs.getOrDefault(ReviewJobStatus.RUNNING, 0L)),
                            model,
                            reads.progress.get(review.getId()),
                            Optional.ofNullable(review.getSetupId())
                                    .map(reads.setups::get)
                                    .orElse(null),
                            versionKind(review),
                            audience(review),
                            null,
                            // An admin outside the team reads a team review's coverage (ADR 0167 decision 3); once
                            // the version ended, its rows go, and coverage would read as zero.
                            state == ReviewContentState.UNAVAILABLE ? List.of() : coverage(practices),
                            // How a review differs from its baseline is a comparison of content.
                            shown ? reads.changes.get(review.getId()) : null));
        }
        return summaries;
    }

    /** What the review pinned, or, for a review from before reviews stored it, what its kind says. */
    static ReviewVersionKind versionKind(Review review) {
        var stored = review.getVersionKind();
        return stored == null ? ReviewVersionKind.ofOlder(review.getKind()) : stored;
    }

    /** Who reads the review, or, for a review from before reviews stored it, never a team (ADR 0167 decision 2). */
    static ReviewAudienceDTO audience(Review review) {
        var stored = review.getAudience();
        return stored == null
                ? new ReviewAudienceDTO(ReviewAudience.ofOlder(review.getKind(), review.getOrigin()), null)
                : new ReviewAudienceDTO(stored, review.getAudienceTeamId());
    }

    /** The planned pairs of each practice level, summed only within that level (ADR 0167 decision 5). */
    static List<ReviewCoverageDTO> coverage(List<ReviewPracticeDTO> practices) {
        var byLevel = new EnumMap<PracticeLevel, ReviewItemCountsDTO>(PracticeLevel.class);
        for (var practice : practices)
            byLevel.merge(practice.level(), practice.itemCounts(), ReviewItemCountsDTO::plus);
        return byLevel.entrySet().stream()
                .map(level -> new ReviewCoverageDTO(level.getKey(), level.getValue()))
                .toList();
    }

    /** Everything a page of summaries reads, each kind of fact in one query for all of its reviews. */
    private final class SummaryReads {
        final Map<UUID, Map<ReviewJobStatus, Long>> jobCounts;
        final Map<UUID, List<ReviewPractice>> assignmentsByReview;
        final Map<Long, Practice> practicesById;
        final Map<Long, PracticeVersion> versionById;
        final Map<UUID, List<PracticeScriptRunDTO>> scriptsByReview;
        final Map<UUID, Map<Long, ReviewItemRepository.PracticeCounts>> memberCounts = new HashMap<>();
        final Map<UUID, Map<Long, ReviewRepository.ResultCounts>> results = new HashMap<>();
        final Map<UUID, Map<FeedbackState, Integer>> feedback = new HashMap<>();
        final ReviewReferences.PageRefs refs;
        final Map<UUID, ReviewProgressDTO> progress;
        /** The setup of each review that a setup started; a deleted setup is not here, and its reviews keep none. */
        final Map<UUID, ReviewSetupRefDTO> setups;
        /** How each closed scan with a baseline differs from it. */
        final Map<UUID, ReviewChangeDTO> changes = new HashMap<>();

        SummaryReads(long ws, List<Review> page) {
            var ids = page.stream().map(Review::getId).toList();
            jobCounts = runtime.jobCounts(ws, ids);
            progress = progressService.progress(
                    ws, page.stream().collect(Collectors.toMap(Review::getId, Review::getStatus)));
            assignmentsByReview =
                    assignments.findByWorkspaceIdAndReviewIdInOrderByReviewIdAscPracticeIdAsc(ws, ids).stream()
                            .collect(Collectors.groupingBy(ReviewPractice::getReviewId));
            var practiceIds = assignmentsByReview.values().stream()
                    .flatMap(List::stream)
                    .map(ReviewPractice::getPracticeId)
                    .distinct()
                    .toList();
            practicesById = practiceIds.isEmpty()
                    ? Map.of()
                    // A trial's draft practice is hidden from every query; this admin read shows trials too.
                    : drafts.withDrafts(() -> practices.findByWorkspaceIdAndIdIn(ws, practiceIds)).stream()
                            .collect(Collectors.toMap(Practice::getId, Function.identity()));
            var versionIds = assignmentsByReview.values().stream()
                    .flatMap(List::stream)
                    .map(ReviewPractice::getPracticeVersionId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            versionById = versionIds.isEmpty()
                    ? Map.of()
                    : versions.findByWorkspaceIdAndIdIn(ws, versionIds).stream()
                            .collect(Collectors.toMap(PracticeVersion::getId, Function.identity()));
            scriptsByReview = scripts.forReviews(ws, ids);
            members.practiceCounts(ws, ids)
                    .forEach(row -> memberCounts
                            .computeIfAbsent(row.getReviewId(), ignored -> new HashMap<>())
                            .put(row.getPracticeId(), row));
            var scans = page.stream()
                    .filter(review -> review.getKind() == ReviewKind.SCAN)
                    .map(Review::getId)
                    .toList();
            var itemReviews = page.stream()
                    .filter(review -> review.getKind() != ReviewKind.SCAN)
                    .map(Review::getId)
                    .toList();
            if (!itemReviews.isEmpty())
                reviews.itemResultCounts(ws, itemReviews).forEach(this::addResults);
            if (!scans.isEmpty()) reviews.scanResultCounts(ws, scans).forEach(this::addResults);
            reviews.feedbackCounts(ws, ids)
                    .forEach(row -> feedback.computeIfAbsent(
                                    row.getReviewId(), ignored -> new EnumMap<>(FeedbackState.class))
                            .put(row.getState(), Math.toIntExact(row.getCount())));
            refs = pageReferences.read(ws, page);
            var setupIds = page.stream()
                    .map(Review::getSetupId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            setups = setupIds.isEmpty()
                    ? Map.of()
                    : reviews.findSetupRefs(ws, setupIds).stream()
                            .collect(Collectors.toMap(ReviewSetupRefDTO::id, Function.identity()));
            readChanges(ws, page);
        }

        /** The baselines that the frozen reports of the page name, read at once. */
        private void readChanges(long ws, List<Review> page) {
            var frozen = new LinkedHashMap<Review, FrozenScanReport>();
            for (var review : page) {
                var report = review.getReport();
                if (review.getKind() == ReviewKind.SCAN
                        && report != null
                        && report.path("baselineScanId").isString())
                    frozen.put(review, json.convertValue(report, FrozenScanReport.class));
            }
            var baselineIds = frozen.values().stream()
                    .map(FrozenScanReport::baselineScanId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            // Read for every page that holds a scan, so that a page costs the same statements whatever it holds.
            if (page.stream().noneMatch(review -> review.getKind() == ReviewKind.SCAN)) return;
            var baselines = reviews.findByWorkspaceIdAndIdIn(ws, baselineIds).stream()
                    .collect(Collectors.toMap(Review::getId, Function.identity()));
            frozen.forEach((review, report) -> {
                var baselineId = report.baselineScanId();
                var baseline = baselineId == null ? null : baselines.get(baselineId);
                // A baseline that is gone, or that closed without a frozen report, leaves the change unknown.
                if (baselineId == null || baseline == null || baseline.getReport() == null) return;
                changes.put(
                        review.getId(),
                        report.changeSince(
                                baselineId,
                                Objects.equals(review.getItemVersion(), baseline.getItemVersion()),
                                json.convertValue(baseline.getReport(), FrozenScanReport.class)));
            });
        }

        private void addResults(ReviewRepository.PracticeResultCounts row) {
            results.computeIfAbsent(row.getReviewId(), ignored -> new HashMap<>())
                    .put(row.getPracticeId(), row);
        }

        /** The review's result counts, of one practice or, with {@code practiceId} null, of all of them. */
        ReviewResultCountsDTO resultCounts(UUID reviewId, @Nullable Long practiceId) {
            var byPractice = results.getOrDefault(reviewId, Map.of());
            var rows = practiceId == null
                    ? byPractice.values()
                    : Optional.ofNullable(byPractice.get(practiceId)).stream().toList();
            return new ReviewResultCountsDTO(
                    Math.toIntExact(rows.stream()
                            .mapToLong(ReviewRepository.ResultCounts::getMet)
                            .sum()),
                    Math.toIntExact(rows.stream()
                            .mapToLong(ReviewRepository.ResultCounts::getNotMet)
                            .sum()),
                    Math.toIntExact(rows.stream()
                            .mapToLong(ReviewRepository.ResultCounts::getDoesNotApply)
                            .sum()),
                    Math.toIntExact(rows.stream()
                            .mapToLong(ReviewRepository.ResultCounts::getCouldNotDetermine)
                            .sum()));
        }
    }

    public ReviewDetailDTO detail(long ws, UUID id) {
        var r = require(ws, id);
        var s = summary(r);
        var snapshot = runtime.runtime(ws, id).orElse(null);
        // A job's error text can quote the reviewed work.
        boolean shown = s.contentState() == ReviewContentState.SHOWN;
        var runtimeDTO = snapshot == null
                ? null
                : new ReviewRuntimeDTO(snapshot.jobs().stream()
                        .map(j -> new ReviewJobDTO(
                                j.id(),
                                j.status(),
                                j.attempt(),
                                j.processingStatus(),
                                j.availableAt(),
                                j.startedAt(),
                                j.completedAt(),
                                j.exitCode(),
                                shown ? j.errorMessage() : null,
                                j.traceId()))
                        .toList());
        return new ReviewDetailDTO(
                s.id(),
                s.contentState(),
                s.kind(),
                s.item(),
                s.itemVersion(),
                s.origin(),
                s.status(),
                s.createdAt(),
                s.completedAt(),
                s.startedBy(),
                s.batchId(),
                s.orderedAt(),
                s.stopReason(),
                s.practices(),
                s.results(),
                s.feedback(),
                s.jobCount(),
                s.activeJobCount(),
                s.model(),
                runtimeDTO,
                usage(ws, id),
                null,
                s.progress(),
                s.setup(),
                s.versionKind(),
                s.audience(),
                s.reviewedVersion(),
                s.coverage(),
                s.change(),
                List.of());
    }

    public ReviewUsageDTO usage(long ws, UUID id) {
        require(ws, id);
        var u = runtime.usage(ws, id);
        return new ReviewUsageDTO(
                u.costUsd() == null ? null : u.costUsd().toPlainString(),
                u.priced(),
                u.includesUpperBound(),
                u.calls(),
                u.inputTokens(),
                u.outputTokens(),
                u.attempts().stream()
                        .map(a -> new ReviewUsageAttemptDTO(
                                a.jobId(),
                                a.attempt(),
                                a.calls(),
                                a.inputTokens(),
                                a.outputTokens(),
                                a.reasoningTokens(),
                                a.cacheReadTokens(),
                                a.cacheWriteTokens(),
                                a.costUsd() == null ? null : a.costUsd().toPlainString(),
                                a.pricingState(),
                                a.includesUpperBound()))
                        .toList());
    }

    private static List<ReviewPracticeDTO> practices(Review review, List<ReviewPractice> rows, SummaryReads reads) {
        var counts = reads.memberCounts.getOrDefault(review.getId(), Map.of());
        var scriptRows = reads.scriptsByReview.getOrDefault(review.getId(), List.of());
        return rows.stream()
                .map(a -> {
                    var p = Objects.requireNonNull(reads.practicesById.get(a.getPracticeId()));
                    var v = a.getPracticeVersionId() == null ? null : reads.versionById.get(a.getPracticeVersionId());
                    var stored = counts.get(a.getPracticeId());
                    var itemCounts = stored == null
                            ? new ReviewItemCountsDTO(0, 0, 0, 0, 0)
                            : new ReviewItemCountsDTO(
                                    Math.toIntExact(stored.getListed()),
                                    Math.toIntExact(stored.getReviewed()),
                                    Math.toIntExact(stored.getReused()),
                                    Math.toIntExact(stored.getWithheld()),
                                    review.getStatus().isTerminal() ? Math.toIntExact(stored.getPending()) : 0);
                    return new ReviewPracticeDTO(
                            p.getSlug(),
                            v == null || v.getName() == null ? "Unknown practice version" : v.getName(),
                            p.getEditedIn(),
                            a.getPracticeVersionId() == null
                                    ? null
                                    : a.getPracticeVersionId().toString(),
                            v == null ? null : v.getNumber(),
                            a.getStatus(),
                            a.getReason(),
                            itemCounts,
                            reads.resultCounts(review.getId(), a.getPracticeId()),
                            scriptRows.stream()
                                    .filter(run ->
                                            run.practiceId().equals(p.getId().toString()))
                                    .max(Comparator.comparingInt(PracticeScriptRunDTO::attempt))
                                    .orElse(null),
                            PracticeLevel.ofOlder(review.getKind()));
                })
                .toList();
    }

    public ItemRefDTO item(Review r) {
        return Objects.requireNonNull(
                references.items(r.getWorkspaceId(), List.of(r.getItemId())).get(r.getItemId()));
    }

    public static ReviewResultCountsDTO counts(Collection<Result> rows) {
        var c = new EnumMap<ResultOutcome, Integer>(ResultOutcome.class);
        rows.forEach(r -> c.merge(r.getOutcome(), 1, Integer::sum));
        return new ReviewResultCountsDTO(
                c.getOrDefault(ResultOutcome.MET, 0),
                c.getOrDefault(ResultOutcome.NOT_MET, 0),
                c.getOrDefault(ResultOutcome.DOES_NOT_APPLY, 0),
                c.getOrDefault(ResultOutcome.COULD_NOT_DETERMINE, 0));
    }
}
