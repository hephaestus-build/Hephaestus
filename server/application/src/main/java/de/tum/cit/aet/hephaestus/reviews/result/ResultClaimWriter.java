package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultClaimWriter {
    private final ItemIndexService itemLocks;
    private final ResultRepository results;
    private final ResultCurrentness currentness;
    private final ReviewRepository reviews;
    private final SubmittedVersions submittedVersions;
    private final ProblemRepository problems;
    private final JsonMapper json;
    private final PracticeTrustMeters trust;
    private final ProblemLineageWriter lineage;
    private final ProblemComparison comparison;

    public Result write(long ws, Review review, ResultCandidate c, Instant at, CapturedTextProbe captured) {
        itemLocks.lock(ws, c.itemId());
        // Only an item review writes lineage, which can change an ended result too. A scan claims many files one after
        // another, so their ended results would come in no id order, and retention deletes such results.
        if (review.getKind() == ReviewKind.ITEM) results.lockOfItemInIdOrder(ws, c.itemId());
        var reviewId = review.getId();
        var result = Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(ws)
                .reviewId(reviewId)
                .practiceId(c.practiceId())
                .practiceVersionId(c.practiceVersionId())
                .itemId(c.itemId())
                .itemVersion(c.itemVersion())
                .developerId(c.developerId())
                .lineageSetupId(review.getLineageSetupId())
                .outcome(c.outcome())
                .summary(c.summary())
                .explanation(c.explanation())
                .severity(c.problems().stream()
                        .map(ProblemCandidate::severity)
                        .min(Comparator.comparingInt(Severity::rank))
                        .orElse(null))
                .evidence(json.valueToTree(c.evidence()))
                .example(c.example() == null ? null : json.valueToTree(c.example()))
                .coverage(json.valueToTree(c.coverage()))
                .recordedAt(at)
                .build();
        var stale = currentness.prepareClaim(ws, result, at);
        if (stale != null) result.end(stale, at);
        var current = stale == null
                ? results.findCurrentClaim(ws, c.practiceId(), c.itemId(), c.developerId(), review.getLineageSetupId())
                : Optional.<Result>empty();
        if (current.isPresent()) {
            var old = results.lockByIdAndWorkspaceId(current.orElseThrow().getId(), ws)
                    .orElseThrow();
            var previous = reviews.findByIdAndWorkspaceId(old.getReviewId(), ws).orElseThrow();
            if (compareClaims(ws, review, result, previous, old) <= 0) result.end(ResultEndReason.OUTRANKED, at);
            else {
                old.end(ResultEndReason.REPLACED, at.isBefore(old.getRecordedAt()) ? old.getRecordedAt() : at);
                results.flush();
            }
        }
        results.saveAndFlush(result);
        // The review's first result is its seal (ADR 0167 decision 2). The update writes it only once.
        if (review.getSealedAt() == null) reviews.recordFirstSeal(ws, reviewId, at);
        var outcome = result.getOutcome();
        TransactionCallbacks.afterCommit(() -> trust.recorded(outcome));
        var ids = c.problems().stream().map(child -> UUID.randomUUID()).toList();
        var identities = identities(ws, review, result.getId(), c, ids);
        var written = new ArrayList<Problem>();
        for (int index = 0; index < ids.size(); index++) {
            var child = c.problems().get(index);
            var id = ids.get(index);
            written.add(problems.save(Problem.builder()
                    .id(id)
                    .workspaceId(ws)
                    .resultId(result.getId())
                    .position(child.position())
                    .key(child.key())
                    .severity(child.severity())
                    .summary(child.summary())
                    .explanation(child.explanation())
                    .citations(json.valueToTree(child.citations()))
                    .basis(json.valueToTree(child.basis()))
                    .nextStep(child.nextStep())
                    .identity(identities.get(id))
                    .build()));
        }
        lineage.record(ws, review, result, c, written, captured, at);
        return result;
    }

    private int compareClaims(long workspaceId, Review review, Result result, Review previous, Result current) {
        if (review.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION
                && previous.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION
                && !Objects.equals(result.getItemVersion(), current.getItemVersion())) {
            var sourceId = itemLocks
                    .find(workspaceId, result.getItemId())
                    .orElseThrow()
                    .ref()
                    .sourceId();
            var incoming = Objects.requireNonNull(SubmittedVersions.Ref.of(sourceId, result.getItemVersion()));
            var live = Objects.requireNonNull(SubmittedVersions.Ref.of(sourceId, current.getItemVersion()));
            var sequences = submittedVersions.numbers(workspaceId, List.of(incoming, live));
            int order = Integer.compare(
                    Objects.requireNonNull(sequences.get(incoming)), Objects.requireNonNull(sequences.get(live)));
            if (order != 0) return order;
        }
        return new ReviewOrder(review.getOrderedAt(), result.getRecordedAt(), review.getId())
                .compareTo(new ReviewOrder(previous.getOrderedAt(), current.getRecordedAt(), previous.getId()));
    }

    /**
     * Each problem's identity by its id, as a later comparison matches it: a file's against its own file, a problem of
     * the reviewed item itself by its first citation. A problem that has none is absent. A pair is on the reviewed item
     * exactly when its practice is item-level, which the review's scope rule holds (check_review_item_scope).
     */
    private Map<UUID, String> identities(long ws, Review review, UUID resultId, ResultCandidate c, List<UUID> ids) {
        var snapshots = new ArrayList<AdmittedProblemSnapshot>();
        for (int index = 0; index < ids.size(); index++)
            snapshots.add(
                    new AdmittedProblemSnapshot(ids.get(index), c.problems().get(index)));
        snapshots.sort(Comparator.comparingInt(problem -> problem.candidate().position()));
        var result = new AdmittedResultSnapshot(resultId, c, snapshots);
        var byIdentity = c.itemId() != review.getItemId()
                ? comparison.identities(
                        result,
                        Objects.requireNonNullElse(
                                itemLocks
                                        .find(ws, c.itemId())
                                        .map(item -> item.ref().path())
                                        .orElse(null),
                                ""))
                : comparison.itemIdentities(result);
        var identities = new HashMap<UUID, String>();
        byIdentity.forEach((identity, problem) -> identities.put(problem.id(), identity));
        return identities;
    }
}
