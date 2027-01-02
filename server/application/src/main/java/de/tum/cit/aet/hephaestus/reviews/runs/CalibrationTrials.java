package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** No caller of the experiment receives the note or expected answer. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@NamedInterface(name = "review", propagate = false)
@RequiredArgsConstructor
public class CalibrationTrials {
    private final CaseHold hold;
    private final CaseEvidence evidence;
    private final ReviewRequestTransactions transactions;
    private final TrialCases cases;
    private final CaseCriteria criteria;
    private final ComparisonPlanner planner;
    private final ReviewRequestAdmission admission;
    private final TrialComparisonsService comparisons;

    /** One trial of a practice version on a saved case. A request with the same key and digest is the same trial. */
    @NamedInterface(name = "review", propagate = false)
    public record Start(UUID caseId, long practice, UUID key, String digest, JsonNode experiment) {}

    @Transactional
    public UUID start(long ws, long account, Start trial) {
        hold.trial(ws, account);
        var savedCase = cases.forTrial(ws, account, trial.caseId());
        var material = cases.material(savedCase);
        if (material.isEmpty()) throw TrialCases.unknown();
        var replay = admission.replay(ws, trial.key(), trial.digest(), ReviewKind.TRIAL);
        if (replay.isPresent()) return replay.orElseThrow();
        var selection = planner.select(savedCase, List.of(trial.practice())).getFirst();
        return comparisons.recordTrial(
                ws, selection, trial.key(), trial.digest(), savedCase, material.orElseThrow(), trial.experiment());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public JsonNode pin(long ws, long account, UUID id) {
        var c = cases.forTrial(ws, account, id);
        var pin = cases.material(c).orElseThrow(TrialCases::unknown).pin();
        return transactions.writeOfWorkspace(ws, () -> {
            var access = new PinnedSources.Access(ws, account, "case", id.toString(), 1, "OPERATIONAL");
            if (!evidence.permitsCase(access, id, pin)) throw TrialCases.unknown();
            return pin;
        });
    }

    @NamedInterface(name = "review", propagate = false)
    public record Criterion(String practiceVersion, String outcome, Instant changedAt) {}

    @Transactional
    public Optional<String> currentExpected(long ws, long account, UUID id, String practiceVersion) {
        cases.forTrial(ws, account, id);
        return criteria.ofCase(ws, id)
                .filter(c -> c.practiceVersion().equals(practiceVersion))
                .map(Criterion::outcome);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Criterion> expected(long ws, long account, UUID id, Instant at) {
        var c = cases.forTrial(ws, account, id);
        var material = cases.material(c);
        if (material.isEmpty()) return Optional.empty();
        return transactions.writeOfWorkspace(ws, () -> {
            var access = new PinnedSources.Access(ws, account, "case", id.toString(), 1, "OPERATIONAL");
            if (!evidence.permitsCase(access, id, material.orElseThrow().pin())) return Optional.empty();
            return criteria.ofCase(ws, id).filter(answer -> answer.changedAt().equals(at));
        });
    }
}
