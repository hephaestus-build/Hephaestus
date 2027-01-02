package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import java.math.BigDecimal;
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
import tools.jackson.databind.json.JsonMapper;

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
    private final TrialPlanner planner;
    private final WorkspaceQueries workspaces;
    private final ReviewRecorder recorder;
    private final ReviewRepository reviews;
    private final JsonMapper json;
    private final TestPrices prices;
    private final ReviewRequestAdmission admission;

    /** One trial of a practice version on a saved case. A request with the same key and digest is the same trial. */
    @NamedInterface(name = "review", propagate = false)
    public record Start(UUID caseId, long practice, UUID key, String digest, JsonNode experiment) {}

    @Transactional
    public Optional<BigDecimal> estimate(
            long ws, long account, UUID id, long practice, ReviewRequest.TestWorkflow workflow) {
        var saved = cases.forTrial(ws, account, id);
        var material = cases.material(saved).orElseThrow(TrialCases::unknown);
        var request = request(saved, material, practice, workflow);
        var workspace = workspaces.findById(ws).orElseThrow(TrialCases::unknown);
        return prices.estimate(ws, account, planner.savedTrial(request, workspace, material.snapshot()));
    }

    @Transactional
    public UUID start(long ws, long account, Start trial) {
        hold.trial(ws, account);
        var savedCase = cases.forTrial(ws, account, trial.caseId());
        var material = cases.material(savedCase).orElseThrow(TrialCases::unknown);
        var replay = admission.replay(ws, trial.key(), trial.digest(), ReviewKind.TRIAL);
        if (replay.isPresent()) return replay.orElseThrow();
        var workflow = new ReviewRequest.TestWorkflow(
                trial.experiment().required("workflow").asString(),
                Long.parseLong(trial.experiment().required("version").asString()));
        var request = request(savedCase, material, trial.practice(), workflow).toBuilder()
                .requestKey(trial.key())
                .requestDigest(trial.digest())
                .build();
        var workspace = workspaces.findById(ws).orElseThrow(TrialCases::unknown);
        var plan = planner.savedTrial(request, workspace, material.snapshot());
        if (plan.needsModel()) prices.model(ws, plan.people());
        if (!(admission.admit(request, workspace) instanceof ReviewRequestAdmission.Admission.Admitted admitted))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.REQUEST_CONFLICT, "This request key was already used.");
        admitted.requireBudget(plan.needsModel());
        var checks = json.createObjectNode().put("savedTrial", true);
        checks.set("experiment", trial.experiment());
        var id = recorder.recordTrial(request, material.snapshot(), plan, checks, savedCase.id());
        var review = reviews.findByIdAndWorkspaceId(id, ws).orElseThrow();
        review.setRuntimePin(material.pin());
        review.setRuntimeManifestId(
                UUID.fromString(material.pin().at("/manifest/id").asString()));
        return id;
    }

    private static ReviewRequest request(
            TrialCases.SavedCase saved,
            TrialCases.Material material,
            long practice,
            ReviewRequest.TestWorkflow workflow) {
        var pinned = material.snapshot();
        if (!pinned.version().value().equals(saved.version())
                || pinned.item().workspaceId() != saved.workspace()
                || pinned.item().itemId() != saved.item()) throw TrialCases.unknown();
        return ReviewRequest.builder()
                .kind(ReviewKind.TRIAL)
                .origin(ReviewOrigin.TRIAL)
                .workspaceId(saved.workspace())
                .requestedById(saved.account())
                .itemId(saved.item())
                .version(pinned.version())
                .practiceIds(List.of(saved.practiceId()))
                .testWorkflow(workflow)
                .practiceVersionId(practice)
                .build();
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
