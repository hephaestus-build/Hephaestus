package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeMeanings;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.ProblemLineage;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.SubmittedBaseline;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanEvidencePolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

/**
 * Records how the problems of a newly written item review result compare with the previous comparable result (ADR 0069
 * L12). Identity, comparability and the proof of absence are the scan comparison's: a problem matches by its key or its
 * first citation, and No longer present needs a judged result of a changed version, unmarked and with
 * trusted coverage. An item review adds one condition, because its problems can cite any path and the model chooses
 * their keys: every text that an earlier problem with that identity quoted must be gone from the newer capture. A renamed key, or a
 * problem that this or another model left out, is then never mistaken for a repair. A row reads its identity from its problem. Rows
 * written publish {@link ProblemLineageRecorded}, so the threads of the item's feedback follow them after the commit.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ProblemLineageWriter {
    private final ResultRepository results;
    private final ResultProofMapper proof;
    private final ProblemComparison comparison;
    private final ScanEvidencePolicy evidence;
    private final ProblemLineageRepository lineage;
    private final ProblemRepository problems;
    private final ApplicationEventPublisher events;
    private final SubmittedBaseline baseline;
    private final PracticeMeanings meanings;

    void record(
            long ws,
            Review review,
            Result result,
            ResultCandidate written,
            List<Problem> problems,
            CapturedTextProbe captured,
            Instant at) {
        // A trial writes no result. A scan compares its files in its own report. A result that ended at once is no
        // current decision: a newer result compares instead.
        var version = result.getPracticeVersionId();
        if (review.getKind() != ReviewKind.ITEM || result.getEndedAt() != null || version == null) return;
        var alike = meanings.keys(ws, Set.of(result.getPracticeId())).alike(Set.of(version));
        var prior = results.findPreviousComparable(ws, result.getId(), alike).orElse(null);
        if (prior == null || prior.isMigratedHistory() || !prior.isAdmissibleProof()) return;
        if (!baseline.admits(review, result.getPracticeId(), prior.getItemVersion())) return;
        var rows = List.of(result, prior);
        AdmittedResultSnapshot before;
        try {
            before = proof.snapshot(prior);
        } catch (IllegalArgumentException | JacksonException unverifiable) {
            // Proof that no longer verifies, such as a problem without a basis from before 1.0, compares with nothing.
            return;
        }
        var after = new AdmittedResultSnapshot(result.getId(), written, snapshots(written, problems));
        var previousKeys = comparison.itemIdentities(before);
        var currentKeys = comparison.itemIdentities(after);
        var recorded = new ArrayList<ProblemLineage>();
        for (var entry : currentKeys.entrySet()) {
            var match = previousKeys.get(entry.getKey());
            var state = match == null
                    ? ProblemBaselineState.NEW
                    : comparison
                                    .itemContent(match.candidate())
                                    .equals(comparison.itemContent(
                                            entry.getValue().candidate()))
                            ? ProblemBaselineState.UNCHANGED
                            : ProblemBaselineState.UPDATED;
            recorded.add(row(result, prior, entry.getValue().id(), match == null ? null : match.id(), state)
                    .recordedAt(at)
                    .build());
        }
        boolean unmarked = evidence.unmarked(review, rows).containsAll(List.of(result.getId(), prior.getId()));
        if (ProblemComparison.provesAbsence(before.candidate(), written, true, true, !unmarked, true))
            for (var entry : previousKeys.entrySet()) {
                if (currentKeys.containsKey(entry.getKey())) continue;
                if (gone(entry.getValue().candidate().citations(), captured)
                        && everyEarlierTextGone(ws, result, alike, entry.getKey(), captured))
                    recorded.add(row(result, prior, null, entry.getValue().id(), ProblemBaselineState.ABSENT)
                            .recordedAt(at)
                            .build());
            }
        if (recorded.isEmpty()) return;
        lineage.saveAll(recorded);
        recordPriorIdentities(ws, previousKeys);
        events.publishEvent(new ProblemLineageRecorded(ws, result.getId()));
    }

    /**
     * A row speaks for each earlier problem with its identity, and a feedback thread can cite any of them. The model
     * chooses the keys, so two problems with one key can quote two texts: each text must be gone, not only the last one.
     */
    private boolean everyEarlierTextGone(
            long ws, Result result, Set<Long> alike, String identity, CapturedTextProbe captured) {
        var earlier = problems.findIdsOfSameIdentity(ws, result.getId(), alike, identity);
        try {
            return problems.findByWorkspaceIdAndIdIn(ws, earlier).stream()
                    .allMatch(problem -> gone(proof.citations(problem), captured));
        } catch (IllegalArgumentException | JacksonException unreadable) {
            return false;
        }
    }

    private static boolean gone(List<EvidenceCitation> cited, CapturedTextProbe captured) {
        return !cited.isEmpty()
                && cited.stream().allMatch(citation -> captured.presence(citation) == CapturedTextProbe.Presence.GONE);
    }

    /**
     * A row's problem holds the identity that the row matched by. A previous problem sealed before problems recorded
     * their identity has none, so it gets the identity that this comparison computed for it.
     */
    private void recordPriorIdentities(long ws, Map<String, AdmittedProblemSnapshot> previousKeys) {
        var stored =
                problems
                        .findIdentities(
                                ws,
                                previousKeys.values().stream()
                                        .map(AdmittedProblemSnapshot::id)
                                        .toList())
                        .stream()
                        .map(ProblemRepository.Identity::id)
                        .collect(Collectors.toSet());
        previousKeys.forEach((identity, problem) -> {
            if (!stored.contains(problem.id())) problems.recordIdentity(ws, problem.id(), identity);
        });
    }

    /** The written problems with their row ids, in the candidate's order. */
    private static List<AdmittedProblemSnapshot> snapshots(ResultCandidate written, List<Problem> problems) {
        var byPosition = problems.stream()
                .sorted(Comparator.comparingInt(Problem::getPosition))
                .toList();
        var candidates = written.problems().stream()
                .sorted(Comparator.comparingInt(ProblemCandidate::position))
                .toList();
        var snapshots = new ArrayList<AdmittedProblemSnapshot>();
        for (int index = 0; index < candidates.size(); index++)
            snapshots.add(new AdmittedProblemSnapshot(byPosition.get(index).getId(), candidates.get(index)));
        return snapshots;
    }

    private static ProblemLineage.ProblemLineageBuilder row(
            Result result,
            Result prior,
            @Nullable UUID problem,
            @Nullable UUID priorProblem,
            ProblemBaselineState state) {
        return ProblemLineage.builder()
                .id(UUID.randomUUID())
                .workspaceId(result.getWorkspaceId())
                .resultId(result.getId())
                .priorResultId(Objects.requireNonNull(prior.getId()))
                .problemId(problem)
                .priorProblemId(priorProblem)
                .comparison(state);
    }
}
