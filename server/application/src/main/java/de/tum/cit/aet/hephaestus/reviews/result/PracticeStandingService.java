package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderText;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeGroupFacts;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.dto.PracticeStandingDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.PracticeStandingResultDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.TrendSupportDTO;
import de.tum.cit.aet.hephaestus.reviews.result.trend.PracticeTrend;
import de.tum.cit.aet.hephaestus.reviews.result.trend.PracticeTrendService;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.StandingBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.TrendDirection;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one reader of standings. The Practice profile reads one developer at chosen moments. Practices across the
 * workspace reads many developers at once, through the same selection, visibility and classification, so the two
 * pages cannot disagree about a developer.
 *
 * <p>Hephaestus reads a processing-qualified snapshot on the server, so this service is available wherever reviews are
 * prepared.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeStandingService {

    private static final int MAX_FEEDBACK_PER_PRACTICE = 5;
    // Decay below 0.5 lets two clean opportunities outweigh two problem-bearing ones; regressions carry the same
    // weight.
    private static final double STANDING_DECAY = 0.4;

    private static final int MAX_STRENGTHS_PER_PRACTICE = 3;

    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;

    private final ResultViewQuery resultViewQuery;
    private final JsonMapper json;
    private final ResultRepository results;
    private final CurrentDeveloperLookup currentDeveloperLookup;
    private final ResultVisibilityPolicy visibilityPolicy;
    private final ReviewPracticeQueries practiceQueries;
    private final PracticeTrendService practiceTrendService;
    private final Clock clock;
    private final QuotesInText quotes;

    /** @param access which quoted work the developer may open now, for the words of the delivered feedback */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public List<PracticeStandingDTO> getStandings(Long workspaceId, QuoteAccess access) {
        return currentDeveloperLookup
                .currentDeveloperId()
                .map(developerId -> visibilityPolicy
                        .asOneRead(
                                workspaceId,
                                () -> readStandingSnapshots(
                                        workspaceId,
                                        List.of(clock.instant()),
                                        history(workspaceId, developerId, practiceTrendService.horizon()),
                                        SourceReadAudience.HUMAN_RECORDED_STANDING,
                                        access))
                        .getFirst())
                .orElse(StandingSnapshot.EMPTY)
                .dtos();
    }

    public StandingSnapshot getStandingSnapshot(Long workspaceId) {
        return currentDeveloperLookup
                .currentDeveloperId()
                .map(developerId -> getStandingSnapshots(workspaceId, developerId, List.of(clock.instant()))
                        .getFirst())
                .orElse(StandingSnapshot.EMPTY);
    }

    /**
     * The developer's standings as they stood at each of {@code edges}, in that order, from one load of the
     * look-back up to the newest edge.
     *
     * <p>An edge bounds only the evidence: the look-back start, the eligible practices, the guidance and the
     * trend horizon are today's, so two snapshots of one developer differ in exactly the results recorded
     * between the two moments. That is the property the practice profile's "what changed" reads off them.
     */
    public List<StandingSnapshot> getStandingSnapshots(Long workspaceId, Long developerId, List<Instant> edges) {
        return visibilityPolicy.asOneRead(
                workspaceId,
                () -> getStandingSnapshots(
                        workspaceId, edges, history(workspaceId, developerId, practiceTrendService.horizon())));
    }

    /**
     * {@link #getStandingSnapshots(Long, Long, List)} read off a history the caller already holds, which reaches
     * back at least to the look-back's start. The history comes from {@link #history(Long, Long, Instant)}.
     */
    public List<StandingSnapshot> getStandingSnapshots(Long workspaceId, List<Instant> edges, History history) {
        return visibilityPolicy.asOneRead(
                workspaceId,
                () -> readStandingSnapshots(
                        workspaceId, edges, history, SourceReadAudience.HUMAN_RECORDED_STANDING, null));
    }

    /**
     * One developer's projected history and its permission decisions, shared within one request. Callers outside
     * the standing reader can access only the permitted views.
     */
    public static final class History {
        private final Instant since;
        private final List<ResultView> views;
        private final Set<UUID> permitted;
        private final Details details;

        private History(Instant since, List<ResultView> views, Set<UUID> permitted, Details details) {
            this.since = since;
            this.views = views;
            this.permitted = permitted;
            this.details = details;
        }

        /** The views the read's purpose permits, in the history's order. */
        public List<ResultView> permittedViews() {
            return views.stream()
                    .filter(view -> permitted.contains(view.result().id()))
                    .toList();
        }

        /** Refuses a history that starts after {@code start}: rows it never loaded would read as absent. */
        public History from(Instant start) {
            if (since.isAfter(start)) {
                throw new IllegalStateException("The history starts after " + start);
            }
            return this;
        }
    }

    /** The developer's Practice page history, for every read of one profile request. */
    public History history(Long workspaceId, Long developerId, Instant since) {
        return history(workspaceId, developerId, since, PURPOSE);
    }

    private History history(Long workspaceId, Long developerId, Instant since, SourceUsePurpose purpose) {
        List<ResultFacts> rows = results.forDevelopersSince(workspaceId, List.of(developerId), since, false);
        return new History(
                since,
                resultViewQuery.viewsOnDemand(workspaceId, rows),
                visibilityPolicy.permitsHistory(workspaceId, rows, purpose),
                details(workspaceId, rows));
    }

    /**
     * What the facts of a result leave out and a standing needs.
     *
     * @param workflowKey the workflow that judged; null for a result of a release before the runs
     * @param markedIncorrect whether an active Incorrect mark keeps the result from replacing an older one
     * @param replacedAt when a newer result, which is deleted since, replaced the result
     * @param severity the severity of the worst problem that the result saw
     */
    private record Detail(
            @Nullable String workflowKey,
            boolean markedIncorrect,
            @Nullable Instant replacedAt,
            @Nullable Severity severity) {
        static final Detail NONE = new Detail(null, false, null, null);

        boolean replacedBy(Instant moment) {
            return replacedAt != null && !replacedAt.isAfter(moment);
        }
    }

    /** The {@link Detail} of each result of one read. A result that was deleted since its facts were read has none. */
    private record Details(Map<UUID, Detail> byResult) {
        Detail of(ResultView view) {
            return byResult.getOrDefault(view.result().id(), Detail.NONE);
        }
    }

    private Details details(long workspaceId, Collection<ResultFacts> rows) {
        if (rows.isEmpty()) return new Details(Map.of());
        Map<UUID, Detail> details = new HashMap<>();
        for (var row : results.findStandingDetails(
                workspaceId, rows.stream().map(ResultFacts::id).distinct().toArray(UUID[]::new)))
            details.put(
                    row.getId(),
                    new Detail(
                            row.getWorkflowKey(),
                            row.getMarkedIncorrect(),
                            row.getReplacedAt(),
                            row.getSeverity() == null ? null : Severity.valueOf(row.getSeverity())));
        return new Details(details);
    }

    /**
     * Standings for model context. The selection and classification are the profile's, but every supporting row
     * needs current, verifiable proof and permission for conversational processing. Human-only historical
     * assessments and a person's No AI choice never enter this read.
     */
    public List<StandingSnapshot> getProcessingStandingSnapshots(
            Long workspaceId, Long developerId, List<Instant> edges) {
        // Every edge reads the same work, so its sources are checked once for all of them.
        return visibilityPolicy.asOneRead(
                workspaceId,
                () -> readStandingSnapshots(
                        workspaceId,
                        edges,
                        history(
                                workspaceId,
                                developerId,
                                practiceTrendService.horizon(),
                                SourceUsePurpose.CONVERSATIONAL_MENTORING),
                        SourceReadAudience.PROCESSING,
                        null));
    }

    /** @param access null for a read that shows no words of delivered feedback: it does not read them */
    private List<StandingSnapshot> readStandingSnapshots(
            Long workspaceId,
            List<Instant> edges,
            History history,
            SourceReadAudience audience,
            @Nullable QuoteAccess access) {
        // One instant for the evidence and the trend, so no result lies inside the read but before the trend.
        Instant since = practiceTrendService.horizon();
        Instant until = Collections.max(edges);
        List<ResultView> window = history.from(since).views.stream()
                .filter(view -> !view.result().recordedAt().isBefore(since)
                        && !view.result().recordedAt().isAfter(until))
                .toList();
        Set<UUID> visible = history.permitted;
        Map<UUID, String> deliveredGuidance = access == null
                ? Map.of()
                : deliveredGuidanceByResult(
                        workspaceId,
                        window.stream()
                                .map(view -> view.result().id())
                                .filter(visible::contains)
                                .collect(Collectors.toSet()),
                        access);
        Eligibility eligibility = eligibility(workspaceId);

        return edges.stream()
                .map(edge -> {
                    StandingRows rows = StandingRows.at(window, history.details, edge);
                    return snapshot(
                            rows,
                            readable(workspaceId, window, rows, edge, audience),
                            eligibility,
                            deliveredGuidance,
                            since);
                })
                .toList();
    }

    /**
     * Every given developer's standings now, over the evidence recorded from {@code since}, from one load of the
     * workspace rather than one profile read per developer. A developer nothing reached gets every eligible practice
     * silent.
     *
     * <p>The same selection and classification as {@link #getStandingSnapshots}, minus the delivered guidance: a
     * reader of the workspace sees counts, never what anyone was told. With the profile's look-back as
     * {@code since}, each developer's snapshot is the one their Practice profile shows now.
     */
    public WorkspaceStandings getWorkspaceStandings(Long workspaceId, Collection<Long> developerIds, Instant since) {
        Eligibility eligibility = eligibility(workspaceId);
        Instant now = clock.instant();
        List<ResultView> window = developerIds.isEmpty() ? List.of() : load(workspaceId, developerIds, since, now);
        StandingRows rows = StandingRows.at(window, details(workspaceId, rowsOf(window)), now);
        // Counts quote nothing, so the workspace read skips the per-result delivery check that quotes need.
        StandingAccess readable = new StandingAccess(Set.of(), standingAccess(workspaceId, rows, now));
        Map<Long, StandingSnapshot> byDeveloper = new LinkedHashMap<>();
        for (Long developerId : developerIds) {
            byDeveloper.put(developerId, snapshot(rows.of(developerId), readable, eligibility, Map.of(), since));
        }
        Map<String, List<PracticeFacts>> practicesByGroup = new LinkedHashMap<>();
        eligibility.practices().stream()
                .sorted(Comparator.comparingInt(PracticeFacts::position))
                .forEach(practice -> {
                    PracticeGroupFacts group = practice.group();
                    if (group != null) {
                        practicesByGroup
                                .computeIfAbsent(group.slug(), slug -> new ArrayList<>())
                                .add(practice);
                    }
                });
        return new WorkspaceStandings(byDeveloper, practicesByGroup);
    }

    /** The current standing over the profile's own look-back: what each developer's Practice profile shows now. */
    public WorkspaceStandings getCurrentWorkspaceStandings(Long workspaceId, Collection<Long> developerIds) {
        return getWorkspaceStandings(workspaceId, developerIds, practiceTrendService.horizon());
    }

    /**
     * Several developers' snapshots, and the practices review is admitted for per group slug, each group's in
     * catalog order: the same list whoever asks, so a reader's own evidence never adds or reorders a practice.
     */
    public record WorkspaceStandings(
            Map<Long, StandingSnapshot> byDeveloper, Map<String, List<PracticeFacts>> eligiblePracticesByGroup) {}

    private List<ResultView> load(Long workspaceId, Collection<Long> developerIds, Instant since, Instant until) {
        // Replaced results load too: the live run that the result of a requested review replaced still stands, and
        // verdictless rows distinguish NO_OPPORTUNITY from NOT_OBSERVED.
        return resultViewQuery
                .viewsOnDemand(workspaceId, results.forDevelopersSince(workspaceId, developerIds, since, false))
                .stream()
                .filter(view -> !view.result().recordedAt().isAfter(until))
                .toList();
    }

    private static List<ResultFacts> rowsOf(Collection<ResultView> views) {
        return views.stream().map(ResultView::result).distinct().toList();
    }

    /**
     * What a standing at one moment reads: the results that stood then, and each piece of work's live run that still
     * stands then.
     */
    private record StandingRows(List<ResultView> current, List<ResultView> live, Details details) {
        static StandingRows at(List<ResultView> window, Details details, Instant edge) {
            Map<WorkKey, List<ResultView>> byWork = new LinkedHashMap<>();
            window.stream()
                    .filter(view -> !view.result().recordedAt().isAfter(edge))
                    .forEach(view -> byWork.computeIfAbsent(WorkKey.of(view.result()), key -> new ArrayList<>())
                            .add(view));
            Set<UUID> standing = new HashSet<>();
            List<ResultView> live = new ArrayList<>();
            byWork.values().forEach(recorded -> {
                ResultsOfWork work = ResultsOfWork.of(recorded, details, edge);
                Map<UUID, ResultView> liveRuns = new LinkedHashMap<>();
                for (ResultView view : work.standing()) {
                    standing.add(view.result().id());
                    work.liveRun(view)
                            .ifPresent(run -> liveRuns.putIfAbsent(run.result().id(), run));
                }
                live.addAll(liveRuns.values());
            });
            return new StandingRows(
                    window.stream()
                            .filter(view -> standing.contains(view.result().id()))
                            .toList(),
                    live,
                    details);
        }

        StandingRows of(Long developerId) {
            return new StandingRows(
                    current.stream()
                            .filter(view ->
                                    developerId.equals(view.result().about().accountId()))
                            .toList(),
                    live.stream()
                            .filter(view ->
                                    developerId.equals(view.result().about().accountId()))
                            .toList(),
                    details);
        }
    }

    /**
     * The rows each use may read: a standing reads {@link ResultVisibilityPolicy#permitsStandingAt}, a quoted
     * result also needs {@link ResultVisibilityPolicy#permitsAt}, which keeps every delivery control, and current
     * sources, which {@link #feedback} checks only for the results it would quote.
     */
    private record StandingAccess(Set<UUID> quotable, Set<UUID> standing) {}

    private StandingAccess readable(
            Long workspaceId, List<ResultView> window, StandingRows rows, Instant edge, SourceReadAudience audience) {
        Set<UUID> permitted = visibilityPolicy.permitsAt(workspaceId, rowsOf(window), purpose(audience), edge);
        if (audience != SourceReadAudience.PROCESSING) {
            return new StandingAccess(permitted, standingAccess(workspaceId, rows, edge));
        }
        // Model context stands only on current proof, so every permitted row's sources are read, in one batch.
        var permittedViews = window.stream()
                .filter(view -> permitted.contains(view.result().id()))
                .toList();
        SourceFreshness.prefetch(permittedViews);
        Set<UUID> current = permittedViews.stream()
                .filter(ResultView::hasCurrentSources)
                .map(view -> view.result().id())
                .collect(Collectors.toSet());
        return new StandingAccess(current, current);
    }

    private static SourceUsePurpose purpose(SourceReadAudience audience) {
        return audience == SourceReadAudience.PROCESSING ? SourceUsePurpose.CONVERSATIONAL_MENTORING : PURPOSE;
    }

    private Set<UUID> standingAccess(Long workspaceId, StandingRows rows, Instant edge) {
        return visibilityPolicy.permitsStandingAt(
                workspaceId,
                rowsOf(Stream.concat(rows.current().stream(), rows.live().stream())
                        .toList()),
                edge);
    }

    private record WorkKey(long practiceId, long itemId, About about) {
        static WorkKey of(ResultFacts result) {
            return new WorkKey(result.practiceId(), result.itemId(), result.about());
        }
    }

    /**
     * The results of one piece of work for one practice and subject that were recorded by one moment, newest first.
     * The results themselves say which of them stood at that moment: each one that none of the others replaced, and
     * none that is deleted since. The rule is that of {@link ResultRepository#REPLACED}. It
     * is read here and not in SQL, because the live run needs to know which result replaced which.
     *
     * <p>Each piece of work's live run that stands at that moment follows from it. The result of a requested or
     * backfilled review replaces the result before it, yet it is a self-selected sample: it neither counts toward nor
     * hides the live run before it. So a result that stood is followed back through the results that it replaced, to
     * the newest live run. A newer live run is that run. A change of the work replaces nothing: the newest decision
     * about the work stands until a newer review of the work replaces it, even when a push started no review of the
     * practice (ADR 0065). Such a result counts but is not quoted: a quote needs current sources, and the lines that
     * it cites may be gone from the new version.
     *
     * <p>A migrated predecessor remains historical assessment only. The classifier keeps it out of current proof,
     * quotes and trends.
     */
    private record ResultsOfWork(List<ResultView> newestFirst, Details details, Instant moment) {
        static ResultsOfWork of(List<ResultView> recorded, Details details, Instant moment) {
            return new ResultsOfWork(
                    recorded.stream()
                            .sorted(Comparator.comparing(PracticeStandingService::order)
                                    .reversed())
                            .toList(),
                    details,
                    moment);
        }

        List<ResultView> standing() {
            return newestFirst.stream()
                    .filter(view -> !details.of(view).replacedBy(moment))
                    .filter(view -> newestFirst.stream().noneMatch(newer -> replaces(newer, view)))
                    .toList();
        }

        Optional<ResultView> liveRun(ResultView standing) {
            ResultView holder = standing;
            while (holder != null && !isLive(holder)) {
                ResultView successor = holder;
                holder = newestFirst.stream()
                        .filter(view -> replaces(successor, view))
                        .filter(view -> stoodUntil(successor, view))
                        .filter(this::stoodOnce)
                        .findFirst()
                        .orElse(null);
            }
            return Optional.ofNullable(holder);
        }

        /**
         * Whether {@code newer} replaces {@code older}: it is later in the order of the reviews, and the same workflow
         * judged both. A result of a release before the runs names no workflow, so it replaces and yields to the
         * result of each workflow. A result that is marked incorrect replaces nothing.
         */
        private boolean replaces(ResultView newer, ResultView older) {
            Detail detail = details.of(newer);
            String workflow = detail.workflowKey();
            String replaced = details.of(older).workflowKey();
            return later(newer, older)
                    && (workflow == null || replaced == null || workflow.equals(replaced))
                    && !detail.markedIncorrect();
        }

        /** False when a result that is deleted since replaced {@code older} before {@code newer} did. */
        private boolean stoodUntil(ResultView newer, ResultView older) {
            Instant replacedAt = details.of(older).replacedAt();
            return replacedAt == null || !replacedAt.isBefore(newer.result().recordedAt());
        }

        /**
         * False for a result that was replaced when it was recorded, because a review later in the order recorded its
         * result first. Such a result never stood, so it neither is a live run nor hides the result before it.
         */
        private boolean stoodOnce(ResultView view) {
            if (details.of(view).replacedBy(view.result().recordedAt())) return false;
            return newestFirst.stream()
                    .noneMatch(newer ->
                            !newer.result().recordedAt().isAfter(view.result().recordedAt()) && replaces(newer, view));
        }
    }

    /** One review can hold two results about one person after an account claim, so the ids decide last. */
    private static boolean later(ResultView newer, ResultView older) {
        int byReview = order(newer).compareTo(order(older));
        return byReview != 0
                ? byReview > 0
                : newer.result().id().toString().compareTo(older.result().id().toString()) > 0;
    }

    private static ReviewOrder order(ResultView view) {
        return new ReviewOrder(
                view.review().getOrderedAt(),
                view.result().recordedAt(),
                view.review().getId());
    }

    // An observation sealed in feedback mode Off or On request never counts, so the chain reads past it.
    private static boolean isLive(ResultView view) {
        return (view.review().getOrigin() == ReviewOrigin.EVENT || view.review().getOrigin() == ReviewOrigin.SCHEDULE)
                && view.countsForGrowth();
    }

    private static Map<String, List<ResultView>> byPractice(Stream<ResultView> rows, Set<UUID> readable) {
        Map<String, List<ResultView>> byPractice = new LinkedHashMap<>();
        rows.filter(view -> readable.contains(view.result().id()))
                .forEach(view -> byPractice
                        .computeIfAbsent(view.practice().slug(), ignored -> new ArrayList<>())
                        .add(view));
        return byPractice;
    }

    private Eligibility eligibility(Long workspaceId) {
        List<PracticeFacts> eligiblePractices = practiceQueries.inUse(workspaceId).stream()
                .filter(practice -> !practice.stopped())
                .filter(practice -> definition(practice).reviewedBy().by() == ReviewedByKind.HEPHAESTUS)
                .toList();
        Map<String, List<String>> eligiblePracticesByGroup = new LinkedHashMap<>();
        for (PracticeFacts practice : eligiblePractices) {
            PracticeGroupFacts group = practice.group();
            if (group != null) {
                eligiblePracticesByGroup
                        .computeIfAbsent(group.slug(), slug -> new ArrayList<>())
                        .add(practice.slug());
            }
        }
        return new Eligibility(eligiblePractices, eligiblePracticesByGroup);
    }

    private record Eligibility(List<PracticeFacts> practices, Map<String, List<String>> practicesByGroup) {}

    private PracticeDefinition definition(PracticeFacts practice) {
        return json.convertValue(practice.current().definition(), PracticeDefinition.class);
    }

    /**
     * Every eligible practice, so absence of review stays distinct from review without a verdict.
     *
     * <p>Current reviews decide a practice they reached with a verdict, from the live runs first. Only a practice
     * no current review decided falls back to outcomes recorded before the current result model, marked as earlier
     * reviews. Such a standing quotes nothing and claims no trend: its rows are readable history, not current proof.
     */
    private StandingSnapshot snapshot(
            StandingRows rows,
            StandingAccess readable,
            Eligibility eligibility,
            Map<UUID, String> deliveredGuidance,
            Instant since) {
        // An observation sealed in feedback mode Off or On request neither decides nor is quoted.
        Map<String, List<ResultView>> current = byPractice(
                rows.current().stream()
                        .filter(view -> !view.result().migratedHistory())
                        .filter(ResultView::countsForGrowth),
                readable.standing());
        Map<String, List<ResultView>> earlier = byPractice(
                Stream.concat(rows.current().stream(), rows.live().stream())
                        .filter(view -> view.result().migratedHistory())
                        .distinct(),
                readable.standing());
        Map<String, List<ResultView>> live =
                byPractice(rows.live().stream().filter(view -> !view.result().migratedHistory()), readable.standing());
        int window = practiceTrendService.standingWindow();
        Map<String, PracticeEvidence> reviewedBySlug = new LinkedHashMap<>();
        for (PracticeFacts practice : eligibility.practices()) {
            reviewedBySlug.put(
                    practice.slug(),
                    PracticeEvidence.classify(current.getOrDefault(practice.slug(), List.of()), rows.details()));
        }
        // Reading whether a result's sources are current reads its work, so only the results a standing could
        // quote are read, all in one batch. A candidate whose sources changed makes room for the next, read then.
        SourceFreshness.prefetch(reviewedBySlug.values().stream()
                .flatMap(evidence -> evidence.quoteCandidates(readable.quotable()))
                .toList());
        SourceFreshness.prefetch(reviewedBySlug.values().stream()
                .flatMap(evidence -> evidence.quoteReserve(readable.quotable()))
                .toList());

        List<StandingSnapshot.PracticeStandingSnapshot> standings = new ArrayList<>();
        for (PracticeFacts practice : eligibility.practices()) {
            String slug = practice.slug();
            PracticeEvidence reviewed = Objects.requireNonNull(reviewedBySlug.get(slug));
            PracticeEvidence recorded =
                    PracticeEvidence.classify(earlier.getOrDefault(slug, List.of()), rows.details());
            List<ResultView> liveRuns = live.getOrDefault(slug, List.of());
            PracticeTrend trend = practiceTrendService.calculateSelectedPractice(liveRuns, since);
            OptionalDouble liveShare = trend.recentMetShare(window, STANDING_DECAY);
            if (reviewed.hasStanding() || liveShare.isPresent()) {
                // A requested review without a verdict leaves a standing live runs still carry.
                double share = liveShare.isPresent()
                        ? liveShare.getAsDouble()
                        : practiceTrendService
                                .selfSelectedMetShare(reviewed.observed(), since, window, STANDING_DECAY)
                                .orElseGet(() -> reviewed.problems().isEmpty() ? 1.0 : 0.0);
                PracticeStandingDTO dto = toStanding(
                        practice,
                        reviewed,
                        StandingScale.classify(share),
                        trend.direction(),
                        TrendSupportDTO.from(trend.support()),
                        readable.quotable(),
                        deliveredGuidance,
                        rows.details(),
                        StandingBasis.CURRENT_REVIEWS);
                standings.add(new StandingSnapshot.PracticeStandingSnapshot(
                        dto, reviewed.observed(), liveRuns, trend, share));
            } else if (recorded.hasStanding()) {
                double share = earlierShare(recorded, since, window);
                PracticeStandingDTO dto = toStanding(
                        practice,
                        recorded,
                        StandingScale.classify(share),
                        null,
                        null,
                        Set.of(),
                        Map.of(),
                        rows.details(),
                        recorded.observed().stream()
                                        .anyMatch(view -> view.result().practiceVersionId() == null)
                                ? StandingBasis.EARLIER_REVIEWS_CRITERIA_UNKNOWN
                                : StandingBasis.EARLIER_REVIEWS);
                standings.add(new StandingSnapshot.PracticeStandingSnapshot(
                        dto, recorded.observed(), List.of(), trend, share));
            } else {
                List<ResultView> withoutVerdict = Stream.concat(
                                reviewed.withoutVerdict().stream(), recorded.withoutVerdict().stream())
                        .toList();
                standings.add(new StandingSnapshot.PracticeStandingSnapshot(
                        silentStanding(practice, withoutVerdict), withoutVerdict, liveRuns, trend, null));
            }
        }
        standings.sort(Comparator.<StandingSnapshot.PracticeStandingSnapshot>comparingInt(
                        standing -> StandingScale.rank(standing.dto().standing()))
                .thenComparingInt(standing -> worstSeverityRank(standing.dto())));
        Map<String, StandingSnapshot.PracticeStandingSnapshot> practices = new LinkedHashMap<>();
        standings.forEach(standing -> practices.put(standing.dto().slug(), standing));
        return new StandingSnapshot(practices, eligibility.practicesByGroup());
    }

    // The live runs first, as for current reviews; requested and backfilled ones only without a live run.
    private double earlierShare(PracticeEvidence recorded, Instant since, int window) {
        Map<Boolean, List<ResultView>> byLiveness =
                recorded.observed().stream().collect(Collectors.partitioningBy(PracticeStandingService::isLive));
        OptionalDouble live = practiceTrendService.selectedMetShare(
                byLiveness.getOrDefault(true, List.of()), since, window, STANDING_DECAY);
        if (live.isPresent()) {
            return live.getAsDouble();
        }
        return practiceTrendService
                .selectedMetShare(byLiveness.getOrDefault(false, List.of()), since, window, STANDING_DECAY)
                .orElseGet(() -> recorded.problems().isEmpty() ? 1.0 : 0.0);
    }

    // Evidence without a verdict cannot establish a trend direction.
    private PracticeStandingDTO silentStanding(PracticeFacts practice, List<ResultView> withoutVerdict) {
        boolean exercised = !withoutVerdict.isEmpty();
        boolean doesNotApplyOnly = exercised
                && withoutVerdict.stream().allMatch(view -> view.result().outcome() == ResultOutcome.DOES_NOT_APPLY);
        PracticeGroupFacts group = practice.group();
        PracticeDefinition definition = definition(practice);
        return new PracticeStandingDTO(
                practice.slug(),
                definition.name(),
                group != null ? group.slug() : null,
                group != null ? group.name() : null,
                definition.guidance().whyItMatters(),
                definition.guidance().whatGoodLooksLike(),
                exercised ? PracticeStanding.NO_OPPORTUNITY : PracticeStanding.NOT_OBSERVED,
                List.of(),
                List.of(),
                null,
                null,
                doesNotApplyOnly,
                null);
    }

    private PracticeStandingDTO toStanding(
            PracticeFacts practice,
            PracticeEvidence evidence,
            PracticeStanding standing,
            @Nullable TrendDirection direction,
            @Nullable TrendSupportDTO trendSupport,
            Set<UUID> quotable,
            Map<UUID, String> deliveredGuidance,
            Details details,
            StandingBasis basis) {
        PracticeGroupFacts group = practice.group();
        PracticeDefinition definition = definition(practice);
        return new PracticeStandingDTO(
                practice.slug(),
                definition.name(),
                group != null ? group.slug() : null,
                group != null ? group.name() : null,
                definition.guidance().whyItMatters(),
                definition.guidance().whatGoodLooksLike(),
                standing,
                feedback(evidence.problems(), MAX_FEEDBACK_PER_PRACTICE, quotable, deliveredGuidance, details),
                feedback(evidence.strengths(), MAX_STRENGTHS_PER_PRACTICE, quotable, deliveredGuidance, details),
                direction,
                trendSupport,
                false,
                basis);
    }

    private List<PracticeStandingResultDTO> feedback(
            List<ResultView> practiceResults,
            int cap,
            Set<UUID> quotable,
            Map<UUID, String> deliveredGuidance,
            Details details) {
        return practiceResults.stream()
                .filter(view -> quotable.contains(view.result().id()))
                .filter(ResultView::hasCurrentSources)
                .limit(cap)
                .map(view -> new PracticeStandingResultDTO(
                        view.result().id(),
                        view.result().summary() == null
                                ? ProviderText.write(view.item().reference(), ProviderText.Detail.SHORT)
                                : view.result().summary(),
                        deliveredGuidance.get(view.result().id()),
                        details.of(view).severity(),
                        view.result().outcome(),
                        view.item(),
                        view.review().getOrigin()))
                .toList();
    }

    public int standingWindow() {
        return practiceTrendService.standingWindow();
    }

    private record PracticeEvidence(
            List<ResultView> problems, List<ResultView> strengths, List<ResultView> withoutVerdict) {
        /** The first problems and strengths that a standing could quote, before their sources are checked. */
        Stream<ResultView> quoteCandidates(Set<UUID> quotable) {
            return Stream.concat(
                    quotable(problems, quotable).limit(MAX_FEEDBACK_PER_PRACTICE),
                    quotable(strengths, quotable).limit(MAX_STRENGTHS_PER_PRACTICE));
        }

        /**
         * The rest of a list whose first candidates did not all read current, so the next ones are read in a second
         * batch rather than one at a time. Asked only after {@link #quoteCandidates} was read.
         */
        Stream<ResultView> quoteReserve(Set<UUID> quotable) {
            return Stream.concat(
                    reserve(quotable(problems, quotable).toList(), MAX_FEEDBACK_PER_PRACTICE),
                    reserve(quotable(strengths, quotable).toList(), MAX_STRENGTHS_PER_PRACTICE));
        }

        private static Stream<ResultView> quotable(List<ResultView> views, Set<UUID> quotable) {
            return views.stream().filter(view -> quotable.contains(view.result().id()));
        }

        private static Stream<ResultView> reserve(List<ResultView> candidates, int cap) {
            var first = candidates.subList(0, Math.min(cap, candidates.size()));
            return first.stream().allMatch(ResultView::hasCurrentSources)
                    ? Stream.empty()
                    : candidates.subList(first.size(), candidates.size()).stream();
        }

        static PracticeEvidence classify(List<ResultView> group, Details details) {
            Map<ResultOutcome, List<ResultView>> byOutcome = group.stream()
                    .collect(Collectors.groupingBy(view -> view.result().outcome()));
            return new PracticeEvidence(
                    bucket(byOutcome, ResultOutcome.NOT_MET).stream()
                            .sorted(Comparator.comparingInt(
                                    view -> rankOf(details.of(view).severity())))
                            .toList(),
                    bucket(byOutcome, ResultOutcome.MET),
                    Stream.concat(
                                    bucket(byOutcome, ResultOutcome.DOES_NOT_APPLY).stream(),
                                    bucket(byOutcome, ResultOutcome.COULD_NOT_DETERMINE).stream())
                            .toList());
        }

        private static List<ResultView> bucket(Map<ResultOutcome, List<ResultView>> byOutcome, ResultOutcome outcome) {
            return byOutcome.getOrDefault(outcome, List.of());
        }

        // Preserve verdictless reviewed work so it remains distinct from work never reviewed.
        List<ResultView> observed() {
            return Stream.concat(Stream.concat(problems.stream(), strengths.stream()), withoutVerdict.stream())
                    .toList();
        }

        boolean hasStanding() {
            return !problems.isEmpty() || !strengths.isEmpty();
        }
    }

    /**
     * One developer's practices as of one moment, verdicts first and worst first, then the silences.
     *
     * @param practices every practice the developer should see, keyed by slug in the order the page lists them
     * @param eligiblePracticesByGroup the slugs of the practices review is admitted for, per group slug
     */
    public record StandingSnapshot(
            Map<String, PracticeStandingSnapshot> practices, Map<String, List<String>> eligiblePracticesByGroup) {
        public static final StandingSnapshot EMPTY = new StandingSnapshot(Map.of(), Map.of());

        /**
         * One practice as the snapshot read it.
         *
         * @param dto the developer-facing response
         * @param evidence the results the standing was read from, verdict or not, in the order
         *     {@link PracticeEvidence#observed()} builds it: problems worst severity first, then strengths, then
         *     the rows that reached no verdict; earlier reviews only for a standing read from them; empty for a
         *     practice nothing reached
         * @param liveRuns each piece of work's live run that still stands, also one that the result of a requested or
         *     backfilled review replaced: what the trend counts
         * @param trend the trend the standing was read off, for a reader that needs the opportunities behind a
         *     standing rather than the label — which practices are holding, and over how many pieces of work
         * @param share the continuous standing of a practice that has one, else null. The level above
         *     aggregates THIS rather than the rendered labels, which would put 0.79 and 0.51 at the same
         *     weight. Kept out of {@link PracticeStandingDTO}: the developer-facing response carries no score.
         */
        public record PracticeStandingSnapshot(
                PracticeStandingDTO dto,
                List<ResultView> evidence,
                List<ResultView> liveRuns,
                PracticeTrend trend,
                @Nullable Double share) {

            /**
             * Whether a practice at {@code STRENGTH} is holding: every one of the newest opportunities its
             * standing was read off came back clean, not merely enough of them. The standing's window is the
             * bar, so a strength carried by an old slip that has decayed out of weight does not read as held.
             *
             * @param window how many of the newest opportunities a standing is read from
             */
            public boolean isHolding(int window) {
                PracticeTrend.CleanWork cleanWork = trend.cleanWork();
                return dto.standing() == PracticeStanding.STRENGTH
                        && cleanWork.count() >= WorkResolution.CLEAN_NEEDED
                        && cleanWork.count() >= Math.min(window, cleanWork.decidedWork());
            }
        }

        public List<PracticeStandingDTO> dtos() {
            return practices.values().stream()
                    .map(PracticeStandingSnapshot::dto)
                    .toList();
        }
    }

    // Practice-page feedback covers several items and cannot describe guidance for one result.
    private Map<UUID, String> deliveredGuidanceByResult(Long ws, Set<UUID> ids, QuoteAccess access) {
        if (ids.isEmpty()) return Map.of();
        var delivered = results.deliveredGuidance(ws, ids);
        var words = quotes.of(
                ws,
                delivered.stream()
                        .collect(Collectors.toMap(
                                ResultRepository.DeliveredGuidance::getResultId,
                                guidance -> Arrays.stream(guidance.getBasis().split(","))
                                        .map(UUID::fromString)
                                        .toList())),
                access);
        return delivered.stream()
                .collect(Collectors.toMap(
                        ResultRepository.DeliveredGuidance::getResultId,
                        guidance -> Objects.requireNonNull(words.get(guidance.getResultId()))
                                .shown(guidance.getBody())));
    }

    private static final int UNRANKED = Integer.MAX_VALUE;

    private static int worstSeverityRank(PracticeStandingDTO practiceStanding) {
        return practiceStanding.toWorkOn().stream()
                .mapToInt(result -> rankOf(result.severity()))
                .min()
                .orElse(UNRANKED);
    }

    private static int rankOf(@Nullable Severity severity) {
        return severity == null ? UNRANKED : severity.rank();
    }
}
