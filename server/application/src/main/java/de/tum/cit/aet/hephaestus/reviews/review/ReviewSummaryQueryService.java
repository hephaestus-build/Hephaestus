package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelNames;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewAudienceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewProgressDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewResultCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSetupRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.report.FrozenScanReport;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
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
    private final ReviewRuntimeQuery runtime;
    private final JsonMapper json;
    private final ReviewProgressService progressService;
    private final ReviewReferences pageReferences;
    private final ReviewFeedbackCounts feedbackCounts;
    private final FeedbackOfResults decisions;

    public Review require(long ws, UUID id) {
        return reviews.findByIdAndWorkspaceId(id, ws)
                .orElseThrow(() -> new EntityNotFoundException("Review", id.toString()));
    }

    /**
     * The review, if the reader reads its content. A team review that the guard does not let the reader read reads as
     * unknown, as one of another workspace.
     */
    public Review requireShown(long ws, UUID id, long accountId) {
        var review = requireForTrialReader(ws, id, accountId);
        if (!pageReferences.shows(ws, review)) throw new EntityNotFoundException("Review", id.toString());
        return review;
    }

    /**
     * A trial quotes the work it read, so another admin reads it only with access to that repository. A saved trial
     * stays with the owner of its case, while the case is available.
     */
    public Review requireForTrialReader(long ws, UUID id, long accountId) {
        var review = require(ws, id);
        boolean readable = review.isSavedTrial()
                ? !review.isTrialOfAnother(accountId) && saved.available(ws, id)
                : access.permitsInHistory(review, accountId);
        if (!readable) throw new EntityNotFoundException("Review", id.toString());
        return review;
    }

    /**
     * The reviews that {@code filter} selects, newest first unless it sorts otherwise.
     *
     * @param setupId the review setup whose history to list (ADR 0167 decision 4), or null for every review
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<ReviewSummaryDTO> list(
            long workspaceId, ReviewFilterParams filter, @Nullable UUID setupId, Pageable page) {
        // The readable teams decide which rows sort and filter by their UTC day, and what a practice
        // filter reads.
        var content = pageReferences.teamContent(workspaceId);
        var found = reviews.search(workspaceId, filter, setupId, content, page);
        var summaries = summaries(workspaceId, found.getContent());
        return found.map(review -> Objects.requireNonNull(summaries.get(review.getId())));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public long count(long workspaceId, ReviewFilterParams filter) {
        return reviews.countMatching(workspaceId, filter, pageReferences.teamContent(workspaceId));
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
                .filter(TeamAudience::shown)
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

    public ReviewDTO view(long ws, UUID id) {
        return json.convertValue(summary(require(ws, id)), ReviewDTO.class);
    }

    public ReviewSummaryDTO summary(Review review) {
        return Objects.requireNonNull(
                summaries(review.getWorkspaceId(), List.of(review)).get(review.getId()));
    }

    /**
     * Each review's summary, keyed by review id, with shared reads for each integration and model however many
     * reviews and practices the page holds.
     */
    public Map<UUID, ReviewSummaryDTO> summaries(long ws, List<Review> page) {
        return summaries(ws, page, false);
    }

    /**
     * Each team review's summary on its team's member routes (ADR 0167 decision 3), for a reader whom the content
     * audience guard admitted to every review of {@code page}. A review shows the version it read and that version's
     * title while the version is available and the source is not suppressed.
     */
    public Map<UUID, ReviewSummaryDTO> memberSummaries(long ws, List<Review> page) {
        return summaries(ws, page, true);
    }

    private Map<UUID, ReviewSummaryDTO> summaries(long ws, List<Review> page, boolean member) {
        if (page.isEmpty()) return Map.of();
        var reads = new SummaryReads(ws, page, member);
        Map<UUID, ReviewSummaryDTO> summaries = new LinkedHashMap<>();
        Map<FrozenModel, String> recordedNames = new HashMap<>();
        for (var review : page) {
            var jobs = reads.jobCounts.getOrDefault(review.getId(), Map.of());
            var assigned = reads.practices.assigned(review);
            var rows = reads.practices.visible(review);
            boolean progressOnly = member && !review.getStatus().isTerminal();
            boolean totals = !progressOnly && rows.size() == assigned.size();
            var model = rows.stream()
                    .map(ReviewPractice::getMethod)
                    .filter(Objects::nonNull)
                    .flatMap(m -> m.models().stream())
                    .filter(m -> m.slot().equals(PracticeModelPurpose.REVIEW_AGENT.slot()) && m.model() != null)
                    .map(m -> Objects.requireNonNull(m.model()))
                    .findFirst()
                    .orElse(null);
            var eventId = review.getEventId();
            var event = eventId == null ? null : reads.refs.events().get(eventId);
            var practices = progressOnly
                    ? List.<ReviewPracticeDTO>of()
                    : reads.practices.summaries(review, practiceId -> reads.resultCounts(review, practiceId));
            var view = reads.member;
            // On the member routes, the first check reads the versions and their titles.
            // The page references read the versions again after the counts: a version that ended in between, and whose
            // rows the job deleted, must not read as shown with zero counts.
            var later = Objects.requireNonNull(reads.refs.states().get(review.getId()));
            var state = view == null || later != ReviewContentState.SHOWN
                    ? later
                    : Objects.requireNonNull(view.states().get(review.getId()));
            boolean shown = state == ReviewContentState.SHOWN;
            // A hidden review's times are its UTC days, and it names no batch, whose other reviews show their own
            // times (ADR 0125 decision 14).
            boolean hidden = state == ReviewContentState.HIDDEN;
            var item = Objects.requireNonNull(reads.refs.items().get(review.getItemId()));
            if (view != null) item = view.titled(review.getId(), item);
            var feedback = shown && totals
                    ? reads.feedback.getOrDefault(review.getId(), ReviewFeedbackCountsDTO.NONE)
                    : ReviewFeedbackCountsDTO.NONE;
            summaries.put(
                    review.getId(),
                    new ReviewSummaryDTO(
                            review.getId(),
                            state,
                            review.getKind(),
                            shown ? item : ReviewContentStates.withheld(item, hidden),
                            shown ? review.getItemVersion() : null,
                            review.getOrigin(),
                            review.getStatus(),
                            hidden ? ReviewContentStates.day(review.getCreatedAt()) : review.getCreatedAt(),
                            hidden ? ReviewContentStates.dayOrNull(review.getCompletedAt()) : review.getCompletedAt(),
                            hidden ? ReviewContentStates.dayOrNull(review.getSealedAt()) : review.getSealedAt(),
                            shown ? event : null,
                            hidden ? null : review.getBatchId(),
                            hidden ? ReviewContentStates.day(review.getOrderedAt()) : review.getOrderedAt(),
                            totals ? review.getStopReason() : null,
                            shown ? practices : List.of(),
                            shown && totals ? reads.resultCounts(review, null) : null,
                            feedback,
                            shown ? reads.outcomes.get(review.getId()) : null,
                            totals
                                    ? Math.toIntExact(jobs.values().stream()
                                            .mapToLong(Long::longValue)
                                            .sum())
                                    : 0,
                            totals
                                    ? Math.toIntExact(jobs.getOrDefault(ReviewJobStatus.QUEUED, 0L)
                                            + jobs.getOrDefault(ReviewJobStatus.RUNNING, 0L))
                                    : 0,
                            shown && !member && model != null
                                    ? recordedNames.computeIfAbsent(
                                            model,
                                            key -> modelNames.recordedModelName(
                                                    ws, key.modelId(), key.providerModelId()))
                                    : null,
                            // How far the run got counts the review's practices: no count of content that is not
                            // available.
                            !totals || state == ReviewContentState.UNAVAILABLE
                                    ? null
                                    : reads.progress.get(review.getId()),
                            Optional.ofNullable(review.getSetupId())
                                    .map(reads.setups::get)
                                    .orElse(null),
                            review.getVersionKind(),
                            audience(review),
                            // A later check that denies the reader withholds the version too.
                            view == null || state == ReviewContentState.HIDDEN
                                    ? null
                                    : view.versions().get(review.getId()),
                            // Planned and processed pairs describe the run. The rows go when the version ends.
                            state == ReviewContentState.UNAVAILABLE ? List.of() : coverage(practices),
                            // How a review differs from its baseline is a comparison of content.
                            shown && totals ? reads.changes.get(review.getId()) : null));
        }
        return summaries;
    }

    /** Who reads the review (ADR 0167 decision 3). */
    static ReviewAudienceDTO audience(Review review) {
        return new ReviewAudienceDTO(review.getAudience(), review.getAudienceTeamId());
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
        final ReviewPracticeSummaries.Reads practices;
        final Map<UUID, Map<Long, ReviewRepository.ResultCounts>> results = new HashMap<>();
        final Map<UUID, ReviewFeedbackCountsDTO> feedback;
        final Map<UUID, FeedbackAfterReviewDTO> outcomes;
        final ReviewReferences.PageRefs refs;
        final Map<UUID, ReviewProgressDTO> progress;
        /** The setup of each review that a setup started; a deleted setup is not here, and its reviews keep none. */
        final Map<UUID, ReviewSetupRefDTO> setups;
        /** How each closed scan with a baseline differs from it. */
        final Map<UUID, ReviewChangeDTO> changes = new HashMap<>();
        /** On the member routes, what the reader reads beyond today's routes; null there. */
        final ReviewReferences.@Nullable MemberView member;

        SummaryReads(long ws, List<Review> page, boolean onMemberRoutes) {
            var ids = page.stream().map(Review::getId).toList();
            member = onMemberRoutes ? pageReferences.member(ws, page) : null;
            jobCounts = runtime.jobCounts(ws, ids);
            progress = progressService.progress(
                    ws, page.stream().collect(Collectors.toMap(Review::getId, Review::getStatus)));
            practices = practiceSummaries.read(ws, ids, onMemberRoutes);
            var scans = page.stream()
                    .filter(review -> review.getKind() == ReviewKind.SCAN)
                    .map(Review::getId)
                    .toList();
            var itemReviews = page.stream()
                    .filter(review -> review.getKind() != ReviewKind.SCAN)
                    .map(Review::getId)
                    .toList();
            var content = !onMemberRoutes && page.stream().anyMatch(r -> r.getAudience() == ReviewAudience.TEAM)
                    ? pageReferences.teamContent(ws)
                    : null;
            var counted = onMemberRoutes ? admittedTeams(page) : content == null ? TeamContent.NONE : content;
            var teams = counted.teamsParameter();
            var ended = counted.endedReviewsParameter();
            if (!itemReviews.isEmpty())
                reviews.itemResultCounts(ws, itemReviews, teams, ended).forEach(this::addResults);
            if (!scans.isEmpty())
                reviews.scanResultCounts(ws, scans, teams, ended).forEach(this::addResults);
            // The member routes show the feedback states that a developer can see.
            outcomes = decisions(ws, page, false);
            feedback = feedbackCounts.byReview(ws, ids, content == null ? TeamContent.NONE : content, onMemberRoutes);
            refs = pageReferences.read(ws, page, content);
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

        /** On the member routes the guard admitted every review, and an ended version's counts are never projected. */
        private static TeamContent admittedTeams(List<Review> page) {
            return new TeamContent(
                    page.stream()
                            .map(Review::getAudienceTeamId)
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet()),
                    Set.of());
        }

        private void addResults(ReviewRepository.PracticeResultCounts row) {
            results.computeIfAbsent(row.getReviewId(), ignored -> new HashMap<>())
                    .put(row.getPracticeId(), row);
        }

        /**
         * The review's result counts, of one practice or, with {@code practiceId} null, of all of them. Null for a
         * personal review, whose results staff do not read: zeros would say that it recorded none.
         */
        @Nullable
        ReviewResultCountsDTO resultCounts(Review review, @Nullable Long practiceId) {
            if (review.getAudience() == ReviewAudience.PERSONAL) return null;
            var byPractice = results.getOrDefault(review.getId(), Map.of());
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

    public ItemRefDTO item(Review r) {
        return Objects.requireNonNull(
                pageReferences.items(r.getWorkspaceId(), List.of(r.getItemId())).get(r.getItemId()));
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
