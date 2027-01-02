package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemAbsenceRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemStates;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.findings.model.ProblemAbsence;
import de.tum.cit.aet.hephaestus.reviews.findings.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one writer of checks. Under the item's lock it stores what a workflow concluded for one target: the check, a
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
public class CheckAdmission {
    private final ItemIndexService itemLocks;
    private final ReviewRepository reviews;
    private final CheckRepository checks;
    private final EvidenceRepository evidence;
    private final ProblemRepository problems;
    private final ProblemAbsenceRepository absences;
    private final FindingRepository findings;
    private final ProblemRecords records;
    private final CheckProofMapper proof;
    private final ProblemComparison comparison;
    private final PinnedEvidence pins;
    private final PracticeTrustMeters trust;
    private final JsonMapper json;

    /**
     * What a workflow concluded for one target.
     *
     * @param targetId the target that closes with the check; null where no run of a workflow made it
     * @param workflowKey the workflow that judged; null exactly when {@code workflowVersionId} is
     * @param copyId the copy of the work that the candidate was read from
     * @param captured whether an earlier quote is still in the work that this review read
     */
    public record Closed(
            CheckCandidate candidate,
            @Nullable UUID targetId,
            @Nullable String workflowKey,
            @Nullable Long workflowVersionId,
            @Nullable UUID copyId,
            CapturedTextProbe captured,
            PinnedEvidence.Reads reads) {
        public Closed {
            if ((workflowKey == null) != (workflowVersionId == null))
                throw new IllegalArgumentException("A workflow has a key and a version");
        }

        String[] sourceKinds() {
            var kinds = new TreeSet<>(candidate.sourceKinds());
            reads.opened().forEach(source -> kinds.add(source.value()));
            return kinds.toArray(String[]::new);
        }
    }

    public record Admitted(ReviewCheck check, List<UUID> findings) {
        public Admitted {
            findings = List.copyOf(findings);
        }
    }

    /**
     * Stores the check in the transaction of its caller.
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
        var order = new ReviewOrder(review.getOrderedAt(), at, review.getId());
        var decision = decide(
                answer,
                known,
                comparison.keys(answer),
                order,
                closed.workflowKey(),
                missingQuotes(workspaceId, known, closed));
        var checkId = closed.reads().checkId();
        var seen = new HashMap<Integer, UUID>();
        var written = new ArrayList<Finding>();
        for (var resolved : decision.findings()) {
            var problem = resolved.finding();
            var id = resolved.prior();
            if (id == null) {
                id = UUID.randomUUID();
                problems.save(Problem.builder()
                        .id(id)
                        .workspaceId(workspaceId)
                        .itemId(answer.itemId())
                        .practiceId(answer.practiceId())
                        .aboutAccountId(about.accountId())
                        .aboutRole(about.role())
                        .key(resolved.key())
                        .build());
            }
            seen.put(problem.position(), id);
            written.add(Finding.builder()
                    .checkId(checkId)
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
        var absent = decision.absent().stream()
                .map(problem -> new ProblemAbsence(checkId, problem, workspaceId))
                .toList();
        var rows = proof.rows(workspaceId, checkId, answer, seen);
        var check = checks.saveAndFlush(ReviewCheck.builder()
                .id(checkId)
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
                .recordedSourceKinds(closed.sourceKinds())
                .recordedAt(at)
                .build());
        if (review.getSealedAt() == null) reviews.recordFirstSeal(workspaceId, review.getId(), at);
        findings.saveAllAndFlush(written);
        absences.saveAllAndFlush(absent);
        evidence.saveAllAndFlush(rows.evidence());
        var outcome = check.getOutcome();
        TransactionCallbacks.afterCommit(() -> trust.recorded(outcome));
        var receipts = closed.reads().receipts();
        if (!receipts.isEmpty()) pins.keepCheck(workspaceId, review.getId(), checkId, receipts);
        return new Admitted(check, written.stream().map(Finding::getId).toList());
    }

    record Resolved(
            ProblemCandidate finding, String key, @Nullable UUID prior) {}

    /** @param absent the problems that the answer proves to be gone from the work */
    record Decision(List<Resolved> findings, List<UUID> absent) {}

    static Decision decide(
            CheckCandidate answer,
            List<ProblemRecords.Tracked> known,
            Map<Integer, String> keys,
            ReviewOrder order,
            @Nullable String workflowKey,
            Set<UUID> gone) {
        var byId = known.stream()
                .collect(Collectors.toMap(record -> record.problem().getId(), record -> record));
        var byKey = known.stream()
                .collect(Collectors.toMap(record -> record.problem().getKey(), record -> record));
        var resolved = new ArrayList<Resolved>();
        var newKeys = new HashSet<String>();
        var named = new HashSet<UUID>();
        for (var problem : answer.problems().stream()
                .sorted(Comparator.comparingInt(ProblemCandidate::position))
                .toList()) {
            var key = Objects.requireNonNull(keys.get(problem.position()));
            var prior = problem.known() == null ? byKey.get(key) : byId.get(problem.known());
            if (prior == null && problem.known() != null)
                throw new IllegalArgumentException("The answer names a problem that this work does not have.");
            if (!(prior == null ? newKeys.add(key) : named.add(prior.problem().getId())))
                throw new IllegalArgumentException("The answer names one problem twice.");
            resolved.add(new Resolved(
                    problem, key, prior == null ? null : prior.problem().getId()));
        }
        var absent = new ArrayList<UUID>();
        for (var record : known) {
            var id = record.problem().getId();
            if (named.contains(id)) continue;
            var last = ProblemStates.lastOf(record.history(), workflowKey, order);
            if (last.isEmpty() || !last.get().seen()) continue;
            var revision =
                    ProblemStates.lastSeen(record.history()).orElseThrow().revision();
            boolean sameRevision = answer.revision().equals(revision);
            boolean proven = switch (answer.outcome()) {
                case MET, DOES_NOT_APPLY -> true;
                case NOT_MET -> !sameRevision && gone.contains(id);
                case COULD_NOT_DETERMINE -> false;
            };
            if (proven) absent.add(id);
        }
        return new Decision(List.copyOf(resolved), List.copyOf(absent));
    }

    /**
     * Each finding of the problem can quote another text, because the workflow chooses the key. So every quote of the
     * problem must be gone from the newer copy of the work, not only the last one. A quote whose text ended proves
     * nothing.
     */
    private Set<UUID> missingQuotes(long workspaceId, List<ProblemRecords.Tracked> known, Closed closed) {
        if (closed.candidate().outcome() != CheckOutcome.NOT_MET || known.isEmpty()) return Set.of();
        var ids = known.stream().map(row -> row.problem().getId()).toList();
        var quotes = evidence.findByWorkspaceIdAndProblemIdInOrderByCheckIdAscOrdinalAsc(workspaceId, ids);
        var gone = new HashSet<UUID>();
        var remaining = new HashSet<UUID>();
        for (var quote : quotes) {
            var id = Objects.requireNonNull(quote.getProblemId());
            if (quote.getQuote() != null
                    && closed.captured().presence(CheckProofMapper.citation(quote)) == CapturedTextProbe.Presence.GONE)
                gone.add(id);
            else remaining.add(id);
        }
        gone.removeAll(remaining);
        return gone;
    }
}
