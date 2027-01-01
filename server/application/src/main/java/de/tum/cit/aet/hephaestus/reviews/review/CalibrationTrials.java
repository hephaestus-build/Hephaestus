package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.calibration.cases.Expectations;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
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
    private final AvailableCases cases;
    private final CaseRows rows;
    private final Expectations expectations;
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
        var material = rows.material(savedCase);
        if (material.isEmpty()) throw AvailableCases.unknown();
        var replay = admission.replay(ws, trial.key(), trial.digest(), ReviewKind.TRIAL);
        if (replay.isPresent()) return replay.orElseThrow();
        var selection = planner.select(savedCase, List.of(trial.practice())).getFirst();
        return comparisons.recordTrial(
                ws, selection, trial.key(), trial.digest(), savedCase, material.orElseThrow(), trial.experiment());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public JsonNode pin(long ws, long account, UUID id) {
        var c = cases.forTrial(ws, account, id);
        var pin = rows.material(c).orElseThrow(AvailableCases::unknown).pin();
        return transactions.writeOfWorkspace(ws, () -> {
            var access = new PinnedSources.Access(ws, account, "case", id.toString(), 1, "OPERATIONAL");
            if (!evidence.permitsCase(access, id, pin)) throw AvailableCases.unknown();
            return pin;
        });
    }

    public record Criterion(String practiceVersion, String outcome, Instant changedAt) {}

    // Automatic adoption judges every target together. A contribution-specific answer cannot stand for them all.
    private Optional<Criterion> criterion(long ws, UUID id) {
        var answers = expectations.ofCases(ws, List.of(id)).getOrDefault(id, List.of());
        if (answers.size() != 1) return Optional.empty();
        var answer = answers.getFirst();
        if (!answer.key().aboutWork() || answer.expected() == null) return Optional.empty();
        return Optional.of(new Criterion(
                Long.toString(answer.decidedAtVersionId()), answer.expected().name(), answer.changedAt()));
    }

    @Transactional
    public Optional<String> currentExpected(long ws, long account, UUID id, String practiceVersion) {
        cases.forTrial(ws, account, id);
        return criterion(ws, id)
                .filter(c -> c.practiceVersion().equals(practiceVersion))
                .map(Criterion::outcome);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Criterion> expected(long ws, long account, UUID id, Instant at) {
        var c = cases.forTrial(ws, account, id);
        var material = rows.material(c);
        if (material.isEmpty()) return Optional.empty();
        return transactions.writeOfWorkspace(ws, () -> {
            var access = new PinnedSources.Access(ws, account, "case", id.toString(), 1, "OPERATIONAL");
            if (!evidence.permitsCase(access, id, material.orElseThrow().pin())) return Optional.empty();
            return criterion(ws, id).filter(answer -> answer.changedAt().equals(at));
        });
    }
}
