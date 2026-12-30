package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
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
    private final PinnedEvidence evidence;
    private final ReviewRequestTransactions transactions;
    private final AvailableCases cases;
    private final CaseRows rows;
    private final ComparisonPlanner planner;
    private final ReviewRequestAdmission admission;
    private final TrialComparisonsService comparisons;

    @Transactional
    public UUID start(long ws, long account, UUID id, long practice, UUID key, String digest, JsonNode experiment) {
        hold.trial(ws, account);
        var capture = cases.forTrial(ws, account, id);
        var material = rows.material(capture);
        if (material.isEmpty()) throw AvailableCases.unknown();
        var replay = admission.replay(ws, key, digest, ReviewKind.TRIAL);
        if (replay.isPresent()) return replay.orElseThrow();
        var selection = planner.select(capture, List.of(practice)).getFirst();
        return comparisons.recordTrial(ws, selection, key, digest, capture, material, experiment);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public JsonNode pin(long ws, long account, UUID id) {
        var c = cases.forTrial(ws, account, id);
        var pin = rows.material(c).orElseThrow(AvailableCases::unknown).pin();
        return transactions.writeOfWorkspace(ws, () -> {
            var access = new PinnedSources.Access(ws, account, "calibration", id.toString(), 1, "OPERATIONAL");
            if (!evidence.permitsCase(access, id, pin)) throw AvailableCases.unknown();
            return pin;
        });
    }

    @Transactional
    public Optional<String> currentExpected(long ws, long account, UUID id) {
        return rows.currentExpected(cases.forTrial(ws, account, id));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<String> expected(long ws, long account, UUID id, Instant at) {
        var c = cases.forTrial(ws, account, id);
        var material = rows.material(c);
        if (material.isEmpty()) return Optional.empty();
        return transactions.writeOfWorkspace(ws, () -> {
            var access = new PinnedSources.Access(ws, account, "calibration", id.toString(), 1, "OPERATIONAL");
            if (!evidence.permitsCase(access, id, material.orElseThrow().pin())) return Optional.empty();
            return rows.expected(c, at);
        });
    }
}
