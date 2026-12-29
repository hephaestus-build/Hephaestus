package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageAdmission;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageSupportReader;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackHistory;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.handler.PublicReviewEligibility;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkflowFeedbackReaders {
    private static final int HISTORY_LIMIT = 30;

    private final ReviewJobAssignments assignments;
    private final AdmittedResultQuery admitted;
    private final ResultRepository results;
    private final PublicReviewEligibility publication;
    private final FeedbackGate gate;
    private final PracticePageAdmission page;
    private final PracticePageSupportReader pageSupport;
    private final WorkflowFeedbackEarlier occurrences;
    private final FeedbackHistoryQuery history;
    private final Clock clock;

    record Entry(
            long person,
            AfterReview.Reader reader,
            List<AdmittedResultSnapshot> rows,
            Set<UUID> lineNotes,
            List<FeedbackHistoryEntry> history,
            @Nullable String publicationContext) {}

    List<Entry> read(ReviewJob job, boolean includeHistory) {
        var review = assignments.review(job);
        if (review.kind() != ReviewKind.ITEM) return List.of();
        long workspace = job.getWorkspaceId();
        var rows = admitted.forAttempt(workspace, review.id(), job.getId(), job.getAttempt()).stream()
                .filter(row -> row.candidate().developerId() != null)
                .toList();
        if (rows.isEmpty()) return List.of();
        var entities =
                results
                        .findByWorkspaceIdAndIdIn(
                                workspace,
                                rows.stream().map(AdmittedResultSnapshot::id).toList())
                        .stream()
                        .collect(Collectors.toMap(Result::getId, Function.identity()));
        var practice = assignments.load(job).stream()
                .collect(Collectors.toMap(assignment -> assignment.id().practiceId(), Function.identity()));
        var people = rows.stream()
                .collect(Collectors.groupingBy(
                        row -> Objects.requireNonNull(row.candidate().developerId()),
                        LinkedHashMap::new,
                        Collectors.toList()));
        var publicResults = publication.publicResultIds(job, rows);
        var now = clock.instant();
        var answered = publication.answeredProblems(job, rows, now);
        var entries = new ArrayList<Entry>();
        people.forEach((person, own) -> {
            var fresh = own.stream()
                    .filter(row -> row.candidate().outcome() == ResultOutcome.NOT_MET
                            && row.problems().stream().anyMatch(problem -> !answered.contains(problem.id())))
                    .toList();
            var work = fresh.stream()
                    .filter(row -> publicResults.contains(row.id()))
                    .filter(row -> canWrite(review, person, entities.get(row.id()), FeedbackDestination.ON_WORK))
                    .toList();
            if (!work.isEmpty())
                entries.add(entry(job, person, AfterReview.Place.WORK, work, practice, answered, includeHistory, null));
            var windows = new HashMap<UUID, PracticePageSupportReader.Selection>();
            var cards = fresh.stream()
                    .filter(row -> canWrite(review, person, entities.get(row.id()), FeedbackDestination.PRACTICE_PAGE))
                    .filter(row -> {
                        var entity = Objects.requireNonNull(entities.get(row.id()));
                        var window =
                                pageSupport.select(workspace, person, entity.getPracticeId(), review.id(), now, null);
                        if (page.decide(entity, window.evidence(), window, now).decision()
                                != PracticePageDecision.ADMIT) return false;
                        windows.put(row.id(), window);
                        return true;
                    })
                    .toList();
            if (!cards.isEmpty()) {
                var earlier = includeHistory
                        ? cards.stream()
                                .flatMap(row -> occurrences
                                        .of(
                                                Objects.requireNonNull(entities.get(row.id())),
                                                Objects.requireNonNull(practice.get(
                                                                row.candidate().practiceId()))
                                                        .practiceSlug(),
                                                Objects.requireNonNull(windows.get(row.id())))
                                        .stream())
                                .distinct()
                                .sorted(Comparator.comparing(AfterReview.EarlierResult::at)
                                        .thenComparing(AfterReview.EarlierResult::id)
                                        .reversed())
                                .toList()
                        : List.<AfterReview.EarlierResult>of();
                entries.add(
                        entry(job, person, AfterReview.Place.PAGE, cards, practice, answered, includeHistory, earlier));
            }
        });
        return List.copyOf(entries);
    }

    private boolean canWrite(
            ReviewSnapshot review, long person, @Nullable Result row, FeedbackDestination destination) {
        return row != null
                && gate.evaluateComposition(review, person, List.of(row), destination)
                        .allowed();
    }

    private Entry entry(
            ReviewJob job,
            long person,
            AfterReview.Place place,
            List<AdmittedResultSnapshot> rows,
            Map<Long, ReviewAssignmentSnapshot> practices,
            Set<UUID> answered,
            boolean includeHistory,
            @Nullable List<AfterReview.EarlierResult> occurrences) {
        var practiceIds = rows.stream().map(row -> row.candidate().practiceId()).collect(Collectors.toSet());
        var slugs = practiceIds.stream()
                .map(id -> Objects.requireNonNull(practices.get(id)).practiceSlug())
                .collect(Collectors.toSet());
        var context = includeHistory && place == AfterReview.Place.WORK
                ? history.publicationContext(
                        job.getWorkspaceId(), job.getInput().itemId(), job.getReviewId(), List.of(person))
                : null;
        var candidates = includeHistory ? earlier(job, person, place, practiceIds) : List.<FeedbackHistoryEntry>of();
        var sameItem = place == AfterReview.Place.PAGE && !candidates.isEmpty()
                ? results
                        .findByWorkspaceIdAndIdIn(
                                job.getWorkspaceId(),
                                candidates.stream()
                                        .flatMap(entry -> entry.resultIds().stream())
                                        .distinct()
                                        .toList())
                        .stream()
                        .filter(row -> row.getItemId() == job.getInput().itemId())
                        .map(Result::getId)
                        .collect(Collectors.toSet())
                : Set.<UUID>of();
        var earlier = candidates.stream()
                .filter(entry -> entry.developerAccountId() == person
                        && entry.destination() == destination(place)
                        && (place == AfterReview.Place.WORK
                                ? Objects.equals(entry.itemId(), job.getInput().itemId())
                                : entry.resultIds().stream().anyMatch(sameItem::contains))
                        && entry.deliveredAt() != null
                        && entry.wordsAllowed()
                        && entry.body() != null
                        && entry.copiesRecorded()
                        && entry.copyAuthorityComplete()
                        && (place != AfterReview.Place.WORK || !coversClosedAdvice(entry, slugs))
                        && entry.practiceSlugs().stream().anyMatch(slugs::contains))
                .toList();
        var said = earlier.stream()
                .map(entry -> new AfterReview.Said(
                        Objects.requireNonNull(entry.deliveredAt()), Objects.requireNonNull(entry.body())))
                .toList();
        var stored = rows.stream()
                .map(row -> result(
                        row,
                        Objects.requireNonNull(practices.get(row.candidate().practiceId())),
                        answered,
                        place))
                .toList();
        var reader = new AfterReview.Reader(
                AfterReview.readerId(job.getReviewId(), person, place),
                Long.toString(person),
                place,
                stored,
                said,
                occurrences);
        var lineNotes = rows.stream()
                .filter(row -> Objects.requireNonNull(
                                practices.get(row.candidate().practiceId()))
                        .practice()
                        .lineNotes())
                .map(AdmittedResultSnapshot::id)
                .collect(Collectors.toUnmodifiableSet());
        return new Entry(person, reader, rows, lineNotes, earlier, context);
    }

    private static boolean coversClosedAdvice(FeedbackHistoryEntry entry, Set<String> slugs) {
        // The text has no per-practice spans to remove.
        var publicHistory = entry.publicHistory();
        return publicHistory != null
                && publicHistory
                        .path("closedPractices")
                        .valueStream()
                        .map(practice -> practice.asString(""))
                        .anyMatch(slugs::contains);
    }

    private List<FeedbackHistoryEntry> earlier(
            ReviewJob job, long person, AfterReview.Place place, Set<Long> practices) {
        long workspace = job.getWorkspaceId();
        var review = job.getReviewId();
        if (place == AfterReview.Place.WORK)
            return history.deliveredOnWork(workspace, job.getInput().itemId(), person, review, HISTORY_LIMIT);
        var routes = practices.stream()
                .map(id -> new PrivateFeedbackHistory.Route(id, FeedbackDestination.PRACTICE_PAGE))
                .toList();
        return history.forPrivateComposition(workspace, review, person, routes, HISTORY_LIMIT).stream()
                .flatMap(read -> read.entries().stream())
                .map(PrivateFeedbackHistory.Entry::feedback)
                .toList();
    }

    static FeedbackDestination destination(AfterReview.Place place) {
        return place == AfterReview.Place.WORK ? FeedbackDestination.ON_WORK : FeedbackDestination.PRACTICE_PAGE;
    }

    private static AfterReview.StoredResult result(
            AdmittedResultSnapshot row,
            ReviewAssignmentSnapshot practice,
            Set<UUID> answered,
            AfterReview.Place place) {
        var candidate = row.candidate();
        var pinned = practice.practice();
        var named = new AfterReview.Practice(practice.practiceSlug(), pinned.name(), pinned.criteria());
        var problems = new ArrayList<AfterReview.Problem>();
        int index = 0;
        for (var problem : row.problems()) {
            var original = problem.candidate();
            if (answered.contains(problem.id())) {
                index += original.citations().size();
                continue;
            }
            var evidence = new ArrayList<AfterReview.Evidence>();
            for (var cite : original.citations()) evidence.add(evidence(index++, cite));
            problems.add(
                    new AfterReview.Problem(original.summary(), original.explanation(), original.severity(), evidence));
        }
        var example = candidate.example();
        String reason = problems.size() == row.problems().size()
                ? candidate.explanation()
                : String.join(
                        " ", problems.stream().map(AfterReview.Problem::what).toList());
        return new AfterReview.StoredResult(
                row.id(),
                named,
                candidate.outcome(),
                reason,
                problems,
                example == null ? null : new AfterReview.Example(evidence(-1, example.citation()), example.note()),
                place == AfterReview.Place.WORK ? pinned.lineNotes() : null);
    }

    static AfterReview.Evidence evidence(int index, EvidenceCitation citation) {
        return new AfterReview.Evidence(
                index, citation.path(), citation.startLine(), citation.endLine(), citation.shownQuote());
    }
}
