package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.reviews.checks.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemState;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The state of a problem, from its findings. Each workflow that checks the practice speaks for itself: a workflow that
 * never saw the problem cannot repair it. So the newest finding of each workflow counts, and the problem is open while
 * one of them saw it.
 */
public final class ProblemStates {
    private ProblemStates() {}

    /**
     * One finding, placed among the others.
     *
     * @param workflowKey the workflow of the result; null for a result of a release before the runs
     * @param order the order of the result's review and of the result in it
     */
    public record Placed(
            UUID checkId,
            boolean seen,
            @Nullable String revision,
            @Nullable String workflowKey,
            ReviewOrder order) {
        static Placed of(FindingRepository.Placed row) {
            return new Placed(
                    row.getCheckId(),
                    row.getSeen(),
                    row.getRevision(),
                    row.getWorkflowKey(),
                    new ReviewOrder(row.getOrderedAt(), row.getRecordedAt(), row.getReviewId()));
        }
    }

    private static final Comparator<Placed> BY_ORDER = Comparator.comparing(Placed::order)
            .thenComparing(placed -> placed.checkId().toString());

    /**
     * The newest finding of each workflow. A result of a release before the runs names no workflow. Its finding
     * stands until any workflow looks again, and it yields to a newer finding of any of them.
     */
    static Collection<Placed> newestOfEachWorkflow(Collection<Placed> findings) {
        var newest = new HashMap<Optional<String>, Placed>();
        for (var finding : findings)
            newest.merge(
                    Optional.ofNullable(finding.workflowKey()),
                    finding,
                    (left, right) -> BY_ORDER.compare(left, right) >= 0 ? left : right);
        var unnamed = newest.get(Optional.<String>empty());
        if (unnamed != null && newest.values().stream().anyMatch(other -> BY_ORDER.compare(other, unnamed) > 0))
            newest.remove(Optional.<String>empty());
        return newest.values();
    }

    /**
     * What workflow {@code workflowKey} last said about the problem before {@code before}: its own newest finding, or
     * a newer one of a result that names no workflow.
     */
    public static Optional<Placed> lastOf(
            Collection<Placed> findings, @Nullable String workflowKey, ReviewOrder before) {
        return findings.stream()
                .filter(finding ->
                        finding.workflowKey() == null || finding.workflowKey().equals(workflowKey))
                .filter(finding -> finding.order().compareTo(before) < 0)
                .max(BY_ORDER);
    }

    /** The newest finding that saw the problem, of any workflow. */
    public static Optional<Placed> lastSeen(Collection<Placed> findings) {
        return findings.stream().filter(Placed::seen).max(BY_ORDER);
    }

    /** The oldest finding that saw the problem, of any workflow. */
    public static Optional<Placed> firstSeen(Collection<Placed> findings) {
        return findings.stream().filter(Placed::seen).min(BY_ORDER);
    }

    /**
     * The finding that decides {@link #of}: the newest one that saw the problem while it is open, else the newest one
     * that did not see it.
     */
    public static Optional<Placed> deciding(Collection<Placed> findings) {
        var newest = newestOfEachWorkflow(findings);
        var seen = newest.stream().filter(Placed::seen).max(BY_ORDER);
        return seen.isPresent() ? seen : newest.stream().max(BY_ORDER);
    }

    /**
     * The state that these findings of one problem give. Without a finding the problem has no state: an erasure took
     * the results that saw it, and the problem goes with them.
     */
    public static Optional<ProblemState> of(Collection<Placed> findings) {
        if (findings.isEmpty()) return Optional.empty();
        var newest = newestOfEachWorkflow(findings);
        if (newest.stream().anyMatch(Placed::seen)) return Optional.of(ProblemState.OPEN);
        var notSeen = newest.stream().max(BY_ORDER).orElseThrow();
        var seen = lastSeen(findings);
        // The result that saw it is gone, so nothing says that this was another look at the same revision.
        if (seen.isEmpty()) return Optional.of(ProblemState.REPAIRED);
        return Optional.of(
                Objects.equals(notSeen.revision(), seen.get().revision())
                        ? ProblemState.WITHDRAWN
                        : ProblemState.REPAIRED);
    }
}
