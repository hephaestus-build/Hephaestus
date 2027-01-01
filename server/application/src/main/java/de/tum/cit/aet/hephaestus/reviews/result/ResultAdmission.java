package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsAdmitted;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.model.ProblemAbsence;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemAbsenceRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemStates;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultValidity;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one writer of results. Under the item's lock it stores what a workflow concluded for one target: the result, a
 * row for each quote, and a finding for each problem of the item that the answer speaks about. No row that it
 * writes changes later. What holds now and the state of a problem are read from these rows, never stored.
 *
 * <p>A problem that the answer names is seen. A problem that the same workflow saw before and that the answer leaves
 * out is recorded as not seen only when the answer proves it: Met and Does not apply say so themselves, and Not met
 * proves it only at another revision from which every quoted text of the problem is gone. Could not determine proves
 * nothing. A problem that is left out stays open.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "admission", propagate = false)
public class ResultAdmission {
    private final ItemIndexService itemLocks;
    private final ResultRepository results;
    private final EvidenceRepository evidence;
    private final ProblemRepository problems;
    private final ProblemAbsenceRepository absences;
    private final FindingRepository findings;
    private final ProblemRecords records;
    private final ResultProofMapper proof;
    private final ProblemComparison comparison;
    private final ResultFreshness freshness;
    private final PracticeTrustMeters trust;
    private final ApplicationEventPublisher events;
    private final JsonMapper json;

    /**
     * What a workflow concluded for one target.
     *
     * @param targetId the target that closes with the result; null where no run of a workflow made it
     * @param workflowKey the workflow that judged; null exactly when {@code workflowVersionId} is
     * @param copyId the copy of the work that the candidate was read from
     * @param captured whether an earlier quote is still in the work that this review read
     */
    public record Closed(
            ResultCandidate candidate,
            @Nullable UUID targetId,
            @Nullable UUID runId,
            @Nullable String workflowKey,
            @Nullable Long workflowVersionId,
            @Nullable UUID copyId,
            CapturedTextProbe captured) {
        public Closed {
            if ((workflowKey == null) != (workflowVersionId == null))
                throw new IllegalArgumentException("A workflow has a key and a version");
        }
    }

    /**
     * @param lapsed why the result does not say what holds, at the moment it is stored; null when it holds or nobody
     *     can tell
     */
    public record Admitted(Result result, @Nullable NoLongerHolds lapsed, List<ResultsAdmitted.ProblemNews> problems) {
        public Admitted {
            problems = List.copyOf(problems);
        }
    }

    /**
     * Stores the result and tells {@link ResultsAdmitted} to the listeners that write in this transaction.
     *
     * @throws IllegalArgumentException when the answer names a problem that the item does not have for this practice
     *     and subject, or names one problem twice
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Admitted admit(long workspaceId, Review review, Closed closed, Instant at) {
        var answer = closed.candidate();
        var item = itemLocks.lock(workspaceId, answer.itemId());
        var about = answer.about();
        var known = records.ofSubject(workspaceId, answer.itemId(), answer.practiceId(), about);
        var byId = known.stream()
                .collect(Collectors.toMap(record -> record.problem().getId(), record -> record));
        var byKey = known.stream()
                .collect(Collectors.toMap(record -> record.problem().getKey(), record -> record));
        var keys = comparison.keys(answer);
        var resultId = UUID.randomUUID();
        var seen = new HashMap<Integer, UUID>();
        var news = new ArrayList<ResultsAdmitted.ProblemNews>();
        var named = new HashSet<UUID>();
        var absent = new ArrayList<ProblemAbsence>();
        var written = new ArrayList<Finding>();
        for (var problem : answer.problems().stream()
                .sorted(Comparator.comparingInt(ProblemCandidate::position))
                .toList()) {
            UUID id;
            if (problem.known() != null) {
                if (!byId.containsKey(problem.known()))
                    throw new IllegalArgumentException("The answer names a problem that this work does not have.");
                id = problem.known();
            } else {
                var key = Objects.requireNonNull(keys.get(problem.position()));
                var stored = byKey.get(key);
                id = stored != null
                        ? stored.problem().getId()
                        : problems.save(Problem.builder()
                                        .id(UUID.randomUUID())
                                        .workspaceId(workspaceId)
                                        .itemId(answer.itemId())
                                        .practiceId(answer.practiceId())
                                        .aboutAccountId(about.accountId())
                                        .aboutRole(about.role())
                                        .key(key)
                                        .build())
                                .getId();
            }
            if (!named.add(id)) throw new IllegalArgumentException("The answer names one problem twice.");
            seen.put(problem.position(), id);
            var before = byId.get(id);
            boolean again = before != null && before.history().stream().anyMatch(ProblemStates.Placed::seen);
            news.add(new ResultsAdmitted.ProblemNews(
                    id,
                    again ? ResultsAdmitted.News.AGAIN : ResultsAdmitted.News.FIRST,
                    problem.severity().name()));
            written.add(Finding.builder()
                    .resultId(resultId)
                    .problemId(id)
                    .workspaceId(workspaceId)
                    .position(problem.position())
                    .severity(problem.severity())
                    .statement(problem.summary())
                    .explanation(problem.explanation())
                    .basis(json.valueToTree(problem.basis()))
                    .nextStep(problem.nextStep())
                    .build());
        }
        var order = new ReviewOrder(review.getOrderedAt(), at, review.getId());
        for (var record : known) {
            var id = record.problem().getId();
            if (named.contains(id)) continue;
            var last = ProblemStates.lastOf(record.history(), closed.workflowKey(), order);
            if (last.isEmpty() || !last.get().seen()) continue;
            var revision =
                    ProblemStates.lastSeen(record.history()).orElseThrow().revision();
            boolean sameRevision = answer.revision().equals(revision);
            boolean proven = switch (answer.outcome()) {
                case MET, DOES_NOT_APPLY -> true;
                case NOT_MET -> !sameRevision && everyQuoteGone(workspaceId, id, closed.captured());
                case COULD_NOT_DETERMINE -> false;
            };
            if (!proven) continue;
            absent.add(new ProblemAbsence(resultId, id, workspaceId));
            news.add(new ResultsAdmitted.ProblemNews(
                    id, sameRevision ? ResultsAdmitted.News.WITHDRAWN : ResultsAdmitted.News.REPAIRED, null));
        }
        var rows = proof.rows(workspaceId, resultId, answer, seen);
        var result = results.saveAndFlush(Result.builder()
                .id(resultId)
                .workspaceId(workspaceId)
                .targetId(closed.targetId())
                .reviewId(review.getId())
                .practiceId(answer.practiceId())
                .practiceVersionId(answer.practiceVersionId())
                .workflowKey(closed.workflowKey())
                .workflowVersionId(closed.workflowVersionId())
                .itemId(answer.itemId())
                .itemKind(item.kind().value())
                .revision(answer.revision())
                .aboutAccountId(about.accountId())
                .aboutRole(about.role())
                .outcome(answer.outcome())
                .summary(answer.summary())
                .explanation(answer.explanation())
                .warrants(rows.warrants())
                .exampleNote(rows.exampleNote())
                .evidenceCopyId(closed.copyId())
                .facts(answer.facts() == null ? null : json.valueToTree(answer.facts()))
                .recordedSourceKinds(answer.sourceKinds().stream().sorted().toArray(String[]::new))
                .recordedAt(at)
                .build());
        if (review.getSealedAt() == null) results.recordFirstSeal(workspaceId, review.getId(), at);
        findings.saveAllAndFlush(written);
        absences.saveAllAndFlush(absent);
        evidence.saveAllAndFlush(rows.evidence());
        var outcome = result.getOutcome();
        TransactionCallbacks.afterCommit(() -> trust.recorded(outcome));
        var validity = freshness.sourceValidity(workspaceId, List.of(result)).get(resultId);
        var lapsed = validity instanceof ResultValidity.Old old ? old.reason() : null;
        // A listener writes what follows from the result in this transaction, so its failure leaves no result behind.
        events.publishEvent(new ResultsAdmitted(
                workspaceId,
                answer.itemId(),
                review.getId(),
                closed.runId(),
                List.of(new ResultsAdmitted.Admitted(
                        resultId,
                        answer.practiceId(),
                        answer.practiceVersionId(),
                        closed.workflowVersionId(),
                        about.accountId(),
                        about.role(),
                        answer.outcome().name(),
                        lapsed == null ? null : lapsed.name(),
                        news)),
                List.of()));
        return new Admitted(result, lapsed, news);
    }

    /**
     * Each finding of the problem can quote another text, because the workflow chooses the key. So every quote of the
     * problem must be gone from the newer copy of the work, not only the last one. A quote whose text ended proves
     * nothing.
     */
    private boolean everyQuoteGone(long workspaceId, UUID problemId, CapturedTextProbe captured) {
        var quotes =
                evidence.findByWorkspaceIdAndProblemIdInOrderByResultIdAscOrdinalAsc(workspaceId, List.of(problemId));
        return !quotes.isEmpty()
                && quotes.stream()
                        .allMatch(quote -> quote.getQuote() != null
                                && captured.presence(ResultProofMapper.citation(quote))
                                        == CapturedTextProbe.Presence.GONE);
    }
}
