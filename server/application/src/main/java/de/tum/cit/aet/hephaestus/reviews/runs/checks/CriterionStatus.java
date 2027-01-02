package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Change;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Status;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * How a person does on one question. Each of the newest pieces of work weighs the same.
 *
 * <p>Each score is between 0, not met, and 1, met. A score can be the mean of thirds, so each border has a tolerance.
 */
final class CriterionStatus {
    private static final int NEWEST = 8;
    private static final int ENOUGH = 4;
    private static final double GOING_WELL = 0.8;
    private static final double MIXED = 0.5;
    /** How many pieces of work the newer half must be better or worse. */
    private static final double DIFFERENCE = 3;

    private static final double TOLERANCE = 1e-9;

    private CriterionStatus() {}

    static Status status(List<Double> newestFirst) {
        if (newestFirst.size() < ENOUGH) return Status.NOT_ENOUGH_YET;
        int pieces = Math.min(NEWEST, newestFirst.size());
        double mean = sum(newestFirst, 0, pieces) / pieces + TOLERANCE;
        if (mean >= GOING_WELL) return Status.GOING_WELL;
        return mean >= MIXED ? Status.MIXED : Status.NEEDS_ATTENTION;
    }

    static @Nullable Change change(List<Double> newestFirst) {
        if (newestFirst.size() < NEWEST) return null;
        double difference = sum(newestFirst, 0, NEWEST / 2) - sum(newestFirst, NEWEST / 2, NEWEST);
        if (Math.abs(difference) < DIFFERENCE - TOLERANCE) return null;
        return difference > 0 ? Change.IMPROVING : Change.DECLINING;
    }

    private static double sum(List<Double> scores, int from, int to) {
        return scores.subList(from, to).stream().mapToDouble(score -> score).sum();
    }
}
