package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.ai.models.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.Standing;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.DeveloperPracticeStandings;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewStopReason;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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

    private final CheckHistoryQuery history;
    private final CheckReaders readers;
    private final QuotedEvidence quoted;
    private final ReviewAssignmentQuery assignments;
    private final RegisteredItemLabels labels;
    private final DeveloperPracticeStandings standings;

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public CheckHistory checks(long workspaceId, long accountId, Instant since, int limit) {
        if (limit < 1 || limit >= CheckHistoryQuery.MAX_LIMIT)
            throw new InvalidInputException("Use a check limit from 1 to " + (CheckHistoryQuery.MAX_LIMIT - 1) + ".");
        var candidates = history.forDeveloper(workspaceId, accountId, since, limit + 1);
        var own = candidates.stream()
                .limit(limit)
                .filter(entry -> ownCheck(entry, workspaceId, accountId))
                .toList();
        var readable =
                own.stream().filter(CheckHistoryEntry::copyAuthorityComplete).toList();
        var open = readable.isEmpty()
                ? Set.<Long>of()
                : readers.withQuotes(workspaceId, accountId, access -> openItems(readable, access));
        var work = labels.modelLabels(
                workspaceId,
                readable.stream()
                        .filter(entry -> open.contains(entry.itemId()))
                        .map(CheckHistoryEntry::item)
                        .toList());
        return new CheckHistory(
                readable.stream()
                        .map(entry -> project(
                                workspaceId, entry, open.contains(entry.itemId()), work.get(entry.itemId()), null))
                        .toList(),
                own.size() - readable.size(),
                candidates.size() > limit);
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Optional<Check> quotedCheck(long workspaceId, long accountId, UUID id) {
        var found = readable(
                workspaceId,
                accountId,
                history.find(workspaceId, id, accountId, SourceUsePurpose.CONVERSATIONAL_MENTORING));
        if (found.isEmpty()) return Optional.empty();
        var entry = found.get();
        var opened = readers.withQuotes(
                workspaceId,
                accountId,
                access -> new Opened(
                        access.mayOpen(entry.itemId()),
                        entry.evidence() == null
                                ? null
                                : quoted.of(workspaceId, accountId, List.of(id), access)
                                        .get(id)));
        return Optional.of(project(
                workspaceId, entry, opened.item(), opened.item() ? label(workspaceId, entry) : null, opened.quotes()));
    }

    /** What the person may see now of the work that one check reviewed. */
    private record Opened(boolean item, QuotedEvidence.@Nullable Shown quotes) {}

    private static Set<Long> openItems(List<CheckHistoryEntry> entries, QuoteAccess access) {
        return entries.stream()
                .map(CheckHistoryEntry::itemId)
                .filter(access::mayOpen)
                .collect(Collectors.toSet());
    }

    private @Nullable ItemLabel label(long workspaceId, CheckHistoryEntry entry) {
        return labels.modelLabels(workspaceId, List.of(entry.item())).get(entry.itemId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AssessmentRecord> assessment(long workspaceId, long accountId, AssessmentKind kind, UUID id) {
        return switch (kind) {
            case CHECK ->
                project(
                                workspaceId,
                                accountId,
                                history.find(workspaceId, id, accountId, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                        .map(AssessmentRecord.class::cast);
            case PRIVATE_CHECK_OUTCOME, SELF_REPORT -> Optional.empty();
        };
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Check> checkOfProblem(long workspaceId, long accountId, UUID problemId) {
        return project(
                workspaceId,
                accountId,
                history.findOfProblem(workspaceId, problemId, accountId, SourceUsePurpose.CONVERSATIONAL_MENTORING));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Standing> standings(long workspaceId, long accountId) {
        return standings.standings(workspaceId, accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<ReviewedItem, ReviewProgress> reviewProgress(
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

    private static ReviewProgress project(ReviewAssignmentQuery.Recorded review) {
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
        return new ReviewProgress(
                review.status().name(),
                reason == null ? null : reason.name(),
                counts == null
                        ? null
                        : new CheckCounts(counts.total(), counts.judged(), counts.withheld(), counts.pending()),
                status);
    }

    private Optional<Check> project(long workspaceId, long accountId, Optional<CheckHistoryEntry> entry) {
        return readable(workspaceId, accountId, entry)
                .map(value -> project(workspaceId, value, true, label(workspaceId, value), null));
    }

    private static Optional<CheckHistoryEntry> readable(
            long workspaceId, long accountId, Optional<CheckHistoryEntry> entry) {
        return entry.filter(CheckHistoryEntry::copyAuthorityComplete)
                .filter(value -> ownCheck(value, workspaceId, accountId));
    }

    private static boolean ownCheck(CheckHistoryEntry entry, long workspaceId, long accountId) {
        return Objects.equals(entry.aboutAccountId(), accountId)
                && entry.item().workspaceId() == workspaceId
                && entry.origin() != ReviewOrigin.TRIAL;
    }

    private Check project(
            long workspaceId,
            CheckHistoryEntry entry,
            boolean namesWork,
            @Nullable ItemLabel label,
            QuotedEvidence.@Nullable Shown quotes) {
        if (evaluation != null) evaluation.record(new EvaluationObservations.RecordRead(workspaceId, entry.checkId()));
        return new Check(
                entry.checkId(),
                entry.reviewId(),
                entry.practiceSlug(),
                entry.practiceName(),
                entry.practiceVersion(),
                namesWork ? entry.itemId() : null,
                entry.itemKind(),
                namesWork ? entry.revision() : null,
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
                                problem.findingId(),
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
