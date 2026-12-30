package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.DeveloperPracticeStandings;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeAssessments implements AssessmentPort {
    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    public void setEvaluationObservations(EvaluationObservations observer) {
        evaluation = observer;
    }

    private final ResultHistoryQuery history;
    private final ResultReaders readers;
    private final QuotedEvidence quoted;
    private final ReviewAssignmentQuery assignments;
    private final RegisteredItemLabels labels;
    private final DeveloperPracticeStandings standings;

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public ObservationHistory observations(long workspaceId, long accountId, Instant since, int limit) {
        if (limit < 1 || limit >= ResultHistoryQuery.MAX_LIMIT)
            throw new InvalidInputException(
                    "Use an observation limit from 1 to " + (ResultHistoryQuery.MAX_LIMIT - 1) + ".");
        var candidates = history.forDeveloper(workspaceId, accountId, since, limit + 1);
        var own = candidates.stream()
                .limit(limit)
                .filter(entry -> ownObservation(entry, workspaceId, accountId))
                .toList();
        var readable =
                own.stream().filter(ResultHistoryEntry::copyAuthorityComplete).toList();
        var work = labels.modelLabels(
                workspaceId, readable.stream().map(ResultHistoryEntry::item).toList());
        var quotes = quotes(workspaceId, accountId, readable);
        return new ObservationHistory(
                readable.stream()
                        .map(entry ->
                                project(workspaceId, entry, work.get(entry.itemId()), quotes.get(entry.resultId())))
                        .toList(),
                own.size() - readable.size(),
                candidates.size() > limit);
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Optional<Observation> quotedObservation(long workspaceId, long accountId, UUID id) {
        var found = history.find(workspaceId, id, accountId, SourceUsePurpose.CONVERSATIONAL_MENTORING);
        var quotes = quotes(workspaceId, accountId, found.stream().toList());
        return project(workspaceId, accountId, found, quotes.get(id));
    }

    private Map<UUID, QuotedEvidence.Shown> quotes(long workspaceId, long accountId, List<ResultHistoryEntry> entries) {
        var ids = entries.stream()
                .filter(entry -> entry.evidence() != null)
                .map(ResultHistoryEntry::resultId)
                .toList();
        if (ids.isEmpty()) return Map.of();
        return readers.withQuotes(workspaceId, accountId, access -> quoted.of(workspaceId, accountId, ids, access));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AssessmentRecord> assessment(long workspaceId, long accountId, AssessmentKind kind, UUID id) {
        return switch (kind) {
            case OBSERVATION ->
                project(
                                workspaceId,
                                accountId,
                                history.find(workspaceId, id, accountId, SourceUsePurpose.CONVERSATIONAL_MENTORING),
                                null)
                        .map(AssessmentRecord.class::cast);
            case PRIVATE_CHECK_OUTCOME, SELF_REPORT -> Optional.empty();
        };
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Observation> observationOfProblem(long workspaceId, long accountId, UUID problemId) {
        return project(
                workspaceId,
                accountId,
                history.findOfProblem(workspaceId, problemId, accountId, SourceUsePurpose.CONVERSATIONAL_MENTORING),
                null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Standing> standings(long workspaceId, long accountId) {
        return standings.standings(workspaceId, accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<ReviewedItem, ReviewCheck> reviewChecks(
            long workspaceId, long accountId, Collection<ReviewedItem> reviewed) {
        var pairs = reviewed.stream()
                .map(pair -> new ReviewAssignmentQuery.ReviewedItem(pair.reviewId(), pair.itemId()))
                .collect(Collectors.toUnmodifiableSet());
        return assignments.recordedForDeveloper(workspaceId, accountId, pairs).entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        entry -> new ReviewedItem(
                                entry.getKey().reviewId(), entry.getKey().itemId()),
                        entry -> project(entry.getValue())));
    }

    private static ReviewCheck project(ReviewAssignmentQuery.Recorded review) {
        var reason = review.stopReason();
        var counts = review.counts();
        var status = review.status().isTerminal()
                        && (reason == ReviewStopReason.PREPARATION_FAILED
                                || reason == ReviewStopReason.EVIDENCE_TOO_LARGE)
                        && counts != null
                        && counts.judged() == 0
                        && counts.pending() == 0
                ? CheckStatus.COULD_NOT_CHECK
                : null;
        return new ReviewCheck(
                review.status().name(),
                reason == null ? null : reason.name(),
                counts == null
                        ? null
                        : new CheckCounts(counts.total(), counts.judged(), counts.withheld(), counts.pending()),
                status);
    }

    private Optional<Observation> project(
            long workspaceId,
            long accountId,
            Optional<ResultHistoryEntry> entry,
            QuotedEvidence.@Nullable Shown quotes) {
        return entry.filter(ResultHistoryEntry::copyAuthorityComplete)
                .filter(value -> ownObservation(value, workspaceId, accountId))
                .map(value -> project(
                        workspaceId,
                        value,
                        labels.modelLabels(workspaceId, List.of(value.item())).get(value.itemId()),
                        quotes));
    }

    private static boolean ownObservation(ResultHistoryEntry entry, long workspaceId, long accountId) {
        return Objects.equals(entry.aboutAccountId(), accountId)
                && entry.item().workspaceId() == workspaceId
                && entry.origin() != ReviewOrigin.TRIAL;
    }

    private Observation project(
            long workspaceId,
            ResultHistoryEntry entry,
            @Nullable ItemLabel label,
            QuotedEvidence.@Nullable Shown quotes) {
        if (evaluation != null) evaluation.record(new EvaluationObservations.RecordRead(workspaceId, entry.resultId()));
        return new Observation(
                entry.resultId(),
                entry.reviewId(),
                entry.practiceSlug(),
                entry.practiceName(),
                entry.practiceVersion(),
                entry.itemId(),
                entry.itemKind(),
                entry.revision(),
                entry.outcome(),
                entry.summary(),
                entry.recordedAt(),
                entry.lapsed(),
                entry.capturedAt(),
                switch (entry.storedWorkVersion()) {
                    case SAME -> StoredWorkVersion.SAME;
                    case DIFFERENT -> StoredWorkVersion.DIFFERENT;
                    case UNKNOWN -> StoredWorkVersion.UNKNOWN;
                },
                entry.activeMarks(),
                entry.problems().stream()
                        .map(problem -> new Problem(
                                problem.problemId(),
                                problem.severity(),
                                problem.summary(),
                                problem.path(),
                                problem.startLine()))
                        .toList(),
                entry.openQuestions(),
                entry.notRead(),
                label == null ? null : new Work(label.withoutTitle().title(), label.number(), label.url()),
                entry.explanation(),
                quotes == null ? null : quotes.evidence(),
                quotes == null ? null : quotes.example(),
                entry.facts(),
                entry.criteria(),
                new HistoryCustody(
                        entry.copyAuthorityComplete(),
                        false,
                        entry.copiedIdentities(),
                        entry.repositoryIds(),
                        entry.sourceJobIds()));
    }
}
