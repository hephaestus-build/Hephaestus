package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialComparisonsService implements TrialComparisons {
    private final OwnerScope owners;
    private final JsonMapper json;
    private final CaseHold hold;
    private final TrialCases cases;
    private final ComparisonPlanner planner;
    private final ReviewRequestAdmission admission;
    private final ReviewRecorder recorder;
    private final ReviewRepository reviews;
    private final TrialReviews trials;
    private final ComparisonReports reports;

    /** Price resolution locks the model and assignment. */
    @Override
    @Transactional
    public ComparisonPlanDTO plan(PersonAct act, long ws, ComparisonRequestDTO request) {
        var versions = request.versions();
        return planner.estimate(cases.require(ws, owners.fromPrincipal(act), request.caseRef()), versions);
    }

    @Override
    @Transactional
    public ComparisonStartedDTO start(PersonAct act, long ws, UUID key, ComparisonRequestDTO request) {
        var versions = request.versions();
        long owner = act.requireSelf();
        hold.trial(ws, owner);
        var id = named("comparison:" + ws + ":" + owner + ":" + key);
        var body = new CanonicalDigest().add(request.caseRef().toString());
        request.practiceVersionIds().forEach(body::add);
        String digest = body.hex();
        if (admission.replay(ws, trialKey(id, 1), digest, ReviewKind.TRIAL).isPresent())
            return new ComparisonStartedDTO(id, reports.reviewIds(ws, owner, id));
        var savedCase = cases.forTrial(ws, owner, request.caseRef());
        var material = cases.material(savedCase).orElseThrow(TrialCases::unknown);
        int position = 0;
        for (var selection : planner.select(savedCase, versions)) {
            recordTrial(ws, selection, trialKey(id, ++position), digest, savedCase, material, null);
        }
        return new ComparisonStartedDTO(id, reports.reviewIds(ws, owner, id));
    }

    @Override
    @Transactional
    public void cancelTrial(PersonAct act, long ws, UUID trial) {
        long owner = act.requireSelf();
        hold.trial(ws, owner);
        trials.cancelSaved(act, ws, trial);
    }

    @Override
    public Report report(PersonAct act, long ws, UUID comparison) {
        return reports.report(act, ws, comparison);
    }

    UUID recordTrial(
            long ws,
            ComparisonPlanner.Selection selection,
            UUID key,
            String digest,
            TrialCases.SavedCase savedCase,
            TrialCases.Material material,
            @Nullable JsonNode experiment) {
        var trial = selection.request().toBuilder()
                .requestKey(key)
                .requestDigest(digest)
                .build();
        if (!(admission.admit(trial, selection.workspace())
                instanceof ReviewRequestAdmission.Admission.Admitted admitted))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.REQUEST_CONFLICT, "This request key was already used.");
        admitted.requireBudget(selection.plan().needsModel());
        var checks = json.createObjectNode().put("savedTrial", true);
        if (experiment != null) checks.set("experiment", experiment);
        var review = recorder.recordTrial(trial, selection.pinned(), selection.plan(), checks, savedCase.id());
        pin(ws, review, material.pin());
        return review;
    }

    void pin(long workspace, UUID id, JsonNode pin) {
        var review = reviews.findByIdAndWorkspaceId(id, workspace).orElseThrow();
        review.setRuntimePin(pin);
        review.setRuntimeManifestId(UUID.fromString(pin.at("/manifest/id").asString()));
    }

    static UUID trialKey(UUID comparison, int position) {
        return named("comparison-trial:" + comparison + ":" + position);
    }

    private static UUID named(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }
}
