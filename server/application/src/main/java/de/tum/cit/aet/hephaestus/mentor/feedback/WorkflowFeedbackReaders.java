package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackCompositionContextService;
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
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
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
    private final FeedbackCompositionContextService page;
    private final PracticePageSupportReader pageSupport;
    private final FeedbackHistoryQuery history;
    private final Clock clock;

    record Entry(
            long person,
            AfterReview.Reader reader,
            List<AdmittedResultSnapshot> rows,
            Set<UUID> lineNotes,
            List<FeedbackHistoryEntry> history,
            @Nullable String publicationContext) {
        List<PersonCopyIdentity> copiedPeople() {
            return history.stream()
                    .flatMap(earlier -> earlier.copiedIdentities().stream())
                    .distinct()
                    .toList();
        }
    }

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
                    .filter(row -> gate.evaluateComposition(
                                    review,
                                    person,
                                    List.of(Objects.requireNonNull(entities.get(row.id()))),
                                    FeedbackDestination.ON_WORK)
                            .allowed())
                    .toList();
            if (!work.isEmpty())
                entries.add(entry(job, person, AfterReview.Place.WORK, work, practice, answered, includeHistory));
            var cards = fresh.stream()
                    .filter(row -> canWritePage(job, person, Objects.requireNonNull(entities.get(row.id())), now))
                    .toList();
            if (!cards.isEmpty())
                entries.add(entry(job, person, AfterReview.Place.PAGE, cards, practice, answered, includeHistory));
        });
        return List.copyOf(entries);
    }

    private boolean canWritePage(ReviewJob job, long person, Result row, Instant now) {
        var window =
                pageSupport.select(job.getWorkspaceId(), person, row.getPracticeId(), job.getReviewId(), now, null);
        return page.pageDecision(row, window.evidence(), window, now).decision() == PracticePageDecision.ADMIT;
    }

    private Entry entry(
            ReviewJob job,
            long person,
            AfterReview.Place place,
            List<AdmittedResultSnapshot> rows,
            Map<Long, ReviewAssignmentSnapshot> practices,
            Set<UUID> answered,
            boolean includeHistory) {
        var practiceIds = rows.stream().map(row -> row.candidate().practiceId()).collect(Collectors.toSet());
        var slugs = practiceIds.stream()
                .map(id -> Objects.requireNonNull(practices.get(id)).practiceSlug())
                .collect(Collectors.toSet());
        var context = includeHistory && place == AfterReview.Place.WORK
                ? history.publicationContext(
                        job.getWorkspaceId(), job.getInput().itemId(), job.getReviewId(), List.of(person))
                : null;
        var candidates = includeHistory ? earlier(job, person, place, practiceIds) : List.<FeedbackHistoryEntry>of();
        var sameItem = place == AfterReview.Place.PAGE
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
                        answered))
                .toList();
        var reader = new AfterReview.Reader(
                id(job.getReviewId(), person, place), Long.toString(person), place, stored, said);
        var lineNotes = rows.stream()
                .filter(row -> Objects.requireNonNull(
                                practices.get(row.candidate().practiceId()))
                        .practice()
                        .lineNotes())
                .map(AdmittedResultSnapshot::id)
                .collect(Collectors.toUnmodifiableSet());
        return new Entry(person, reader, rows, lineNotes, earlier, context);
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

    static UUID id(UUID review, long person, AfterReview.Place place) {
        return UUID.nameUUIDFromBytes((review + "/" + person + "/" + place).getBytes(StandardCharsets.UTF_8));
    }

    static FeedbackDestination destination(AfterReview.Place place) {
        return place == AfterReview.Place.WORK ? FeedbackDestination.ON_WORK : FeedbackDestination.PRACTICE_PAGE;
    }

    private static AfterReview.StoredResult result(
            AdmittedResultSnapshot row, ReviewAssignmentSnapshot practice, Set<UUID> answered) {
        var candidate = row.candidate();
        var definition = practice.practice().definition();
        var named = new AfterReview.Practice(practice.practiceSlug(), definition.name(), definition.criteria());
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
                example == null ? null : new AfterReview.Example(evidence(-1, example.citation()), example.note()));
    }

    private static AfterReview.Evidence evidence(int index, EvidenceCitation citation) {
        return new AfterReview.Evidence(
                index, citation.path(), citation.startLine(), citation.endLine(), citation.shownQuote());
    }
}
