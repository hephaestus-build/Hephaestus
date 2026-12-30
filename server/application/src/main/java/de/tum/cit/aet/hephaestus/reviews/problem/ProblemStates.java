package de.tum.cit.aet.hephaestus.reviews.problem;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemState;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The state of a problem, from its sightings. Each workflow that checks the practice speaks for itself: a workflow that
 * never saw the problem cannot repair it. So the newest sighting of each workflow counts, and the problem is open while
 * one of them saw it.
 */
public final class ProblemStates {
    private ProblemStates() {}

    /**
     * One sighting, placed among the others.
     *
     * @param workflowKey the workflow of the result; null for a result of a release before the runs
     * @param order the order of the result's review and of the result in it
     */
    public record Placed(
            UUID resultId,
            boolean seen,
            @Nullable String revision,
            @Nullable String workflowKey,
            ReviewOrder order) {
        static Placed of(SightingRepository.Placed row) {
            return new Placed(
                    row.getResultId(),
                    row.getSeen(),
                    row.getRevision(),
                    row.getWorkflowKey(),
                    new ReviewOrder(row.getOrderedAt(), row.getRecordedAt(), row.getReviewId()));
        }
    }

    private static final Comparator<Placed> BY_ORDER = Comparator.comparing(Placed::order)
            .thenComparing(placed -> placed.resultId().toString());

    /**
     * The newest sighting of each workflow. A result of a release before the runs names no workflow. Its sighting
     * stands until any workflow looks again, and it yields to a newer sighting of any of them.
     */
    static Collection<Placed> newestOfEachWorkflow(Collection<Placed> sightings) {
        var newest = new HashMap<Optional<String>, Placed>();
        for (var sighting : sightings)
            newest.merge(
                    Optional.ofNullable(sighting.workflowKey()),
                    sighting,
                    (left, right) -> BY_ORDER.compare(left, right) >= 0 ? left : right);
        var unnamed = newest.get(Optional.<String>empty());
        if (unnamed != null && newest.values().stream().anyMatch(other -> BY_ORDER.compare(other, unnamed) > 0))
            newest.remove(Optional.<String>empty());
        return newest.values();
    }

    /**
     * What workflow {@code workflowKey} last said about the problem before {@code before}: its own newest sighting, or
     * a newer one of a result that names no workflow.
     */
    public static Optional<Placed> lastOf(
            Collection<Placed> sightings, @Nullable String workflowKey, ReviewOrder before) {
        return sightings.stream()
                .filter(sighting ->
                        sighting.workflowKey() == null || sighting.workflowKey().equals(workflowKey))
                .filter(sighting -> sighting.order().compareTo(before) < 0)
                .max(BY_ORDER);
    }

    /** The newest sighting that saw the problem, of any workflow. */
    public static Optional<Placed> lastSeen(Collection<Placed> sightings) {
        return sightings.stream().filter(Placed::seen).max(BY_ORDER);
    }

    /** The oldest sighting that saw the problem, of any workflow. */
    public static Optional<Placed> firstSeen(Collection<Placed> sightings) {
        return sightings.stream().filter(Placed::seen).min(BY_ORDER);
    }

    /**
     * The sighting that decides {@link #of}: the newest one that saw the problem while it is open, else the newest one
     * that did not see it.
     */
    public static Optional<Placed> deciding(Collection<Placed> sightings) {
        var newest = newestOfEachWorkflow(sightings);
        var seen = newest.stream().filter(Placed::seen).max(BY_ORDER);
        return seen.isPresent() ? seen : newest.stream().max(BY_ORDER);
    }

    /**
     * The state that these sightings of one problem give. Without a sighting the problem has no state: an erasure took
     * the results that saw it, and the problem goes with them.
     */
    public static Optional<ProblemState> of(Collection<Placed> sightings) {
        if (sightings.isEmpty()) return Optional.empty();
        var newest = newestOfEachWorkflow(sightings);
        if (newest.stream().anyMatch(Placed::seen)) return Optional.of(ProblemState.OPEN);
        var notSeen = newest.stream().max(BY_ORDER).orElseThrow();
        var seen = lastSeen(sightings);
        // The result that saw it is gone, so nothing says that this was another look at the same revision.
        if (seen.isEmpty()) return Optional.of(ProblemState.REPAIRED);
        return Optional.of(
                Objects.equals(notSeen.revision(), seen.get().revision())
                        ? ProblemState.WITHDRAWN
                        : ProblemState.REPAIRED);
    }
}
