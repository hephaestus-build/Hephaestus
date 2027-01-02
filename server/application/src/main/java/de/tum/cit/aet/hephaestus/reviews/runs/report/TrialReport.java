package de.tum.cit.aet.hephaestus.reviews.runs.report;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.modulith.NamedInterface;

/**
 * What a trial keeps in its review's report: each candidate that admission accepted, in place of a check (ADR 0118
 * decision 8). A withheld or refused practice keeps its reason on its membership, as in any review.
 */
@NamedInterface(name = "review", propagate = false)
public record TrialReport(int schemaVersion, List<CheckCandidate> candidates) {
    public static final int VERSION = 1;

    public TrialReport {
        candidates = List.copyOf(candidates);
    }

    public static TrialReport empty() {
        return new TrialReport(VERSION, List.of());
    }

    public TrialReport with(CheckCandidate candidate) {
        var all = new ArrayList<>(candidates);
        all.add(candidate);
        return new TrialReport(VERSION, all);
    }
}
