package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewCosts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialComparisonsService implements TrialComparisons {
    private final OwnerScope owners;
    private final CaseHold hold;
    private final AvailableCases cases;
    private final CaseRows rows;

    private final ComparisonPlanner planner;
    private final ReviewRequestAdmission admission;
    private final ReviewRecorder recorder;
    private final ReviewRepository reviews;
    private final ReviewTermination termination;
    private final ReviewRuntimeQuery runtime;
    private final ReviewCosts costs;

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
        long owner = hold.hold(act, ws);
        var id = named("comparison:" + ws + ":" + owner + ":" + key);
        var body = new CanonicalDigest().add(request.caseRef().toString());
        request.practiceVersionIds().forEach(body::add);
        String digest = body.hex();
        if (admission.replay(ws, trialKey(id, 1), digest, ReviewKind.TRIAL).isPresent())
            return new ComparisonStartedDTO(id, ids(trials(ws, owner, id)));
        var capture = cases.require(ws, owner, request.caseRef());
        int position = 0;
        for (var selection : planner.select(capture, versions)) {
            var trial = selection.request().toBuilder()
                    .requestKey(trialKey(id, ++position))
                    .requestDigest(digest)
                    .build();
            if (!(admission.admit(trial, selection.workspace())
                    instanceof ReviewRequestAdmission.Admission.Admitted admitted))
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.REQUEST_CONFLICT, "This request key was already used.");
            var plan = admitted.checkBudget(selection.plan());
            // A detached trial must still refuse live capture.
            plan.checks().put("savedTrial", true);
            plan.checks().put("comparisonId", id.toString());
            var read = new ReviewSourceReads.UnlockedRead(Map.of(), selection.sources(), Map.of());
            recorder.record(trial, selection.workspace(), selection.pinned(), plan, read, capture.id());
        }
        return new ComparisonStartedDTO(id, ids(trials(ws, owner, id)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ActiveComparisonDTO> active(long workspaceId) {
        var result = new LinkedHashMap<UUID, List<ActiveComparisonDTO.Test>>();
        for (var row : reviews.activeComparisons(workspaceId)) {
            result.computeIfAbsent(row.getComparisonId(), _ -> new ArrayList<>())
                    .add(new ActiveComparisonDTO.Test(
                            row.getState(),
                            row.getStartedAt(),
                            row.getCompletedAt(),
                            row.getHold(),
                            row.getAttempt(),
                            row.getModels(),
                            row.getTokens()));
        }
        return result.entrySet().stream()
                .map(entry -> new ActiveComparisonDTO(
                        entry.getKey(),
                        entry.getValue().getFirst().startedAt(),
                        entry.getValue().stream().anyMatch(test -> test.state().equals("RUNNING")),
                        entry.getValue()))
                .toList();
    }

    @Override
    @Transactional
    public void cancelTrial(PersonAct act, long ws, UUID trial) {
        long owner = hold.hold(act, ws);
        var saved = reviews.findByIdAndWorkspaceId(trial, ws)
                .filter(review -> Objects.equals(review.getRequestedById(), owner))
                .map(Review::getSavedCaseId)
                .orElseThrow(AvailableCases::unknown);
        cases.require(ws, owner, saved);
        termination.cancel(ws, trial);
    }

    @Override
    @Transactional(readOnly = true)
    public Report report(PersonAct act, long ws, UUID comparison) {
        long owner = owners.fromPrincipal(act);
        var trials = trials(ws, owner, comparison);
        var first = trials.getFirst();
        var capture = cases.require(ws, owner, Objects.requireNonNull(first.getSavedCaseId()));
        var ids = ids(trials);
        return new Report(
                rows.saved(capture).orElseThrow(AvailableCases::unknown),
                first.getCreatedAt(),
                ids,
                runtime.usageByReview(ws, Set.copyOf(ids)),
                costs.reviewModels(ws, Set.copyOf(ids)));
    }

    /** The trials that still name their case, in the order of the versions. Their request keys derive from the ID. */
    private List<Review> trials(long ws, long owner, UUID comparison) {
        var keys = List.of(trialKey(comparison, 1), trialKey(comparison, 2));
        var trials = reviews.findByWorkspaceIdAndRequestedByIdAndRequestKeyIn(ws, owner, keys).stream()
                .filter(review -> review.getSavedCaseId() != null)
                .sorted(Comparator.comparingInt(review -> keys.indexOf(review.getRequestKey())))
                .toList();
        if (trials.isEmpty()) throw AvailableCases.unknown();
        return trials;
    }

    private static List<UUID> ids(List<Review> trials) {
        return trials.stream().map(Review::getId).toList();
    }

    static UUID trialKey(UUID comparison, int position) {
        return named("comparison-trial:" + comparison + ":" + position);
    }

    private static UUID named(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }
}
