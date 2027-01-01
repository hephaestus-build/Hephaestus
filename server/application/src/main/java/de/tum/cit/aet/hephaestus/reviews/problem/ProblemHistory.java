package de.tum.cit.aet.hephaestus.reviews.problem;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "problem", propagate = false)
public final class ProblemHistory {
    private ProblemHistory() {}

    /** A problem stays in the history while a result either reports it or proves it absent. */
    public static final String ROWS = """
            (SELECT workspace_id, result_id, problem_id, true AS seen FROM finding WHERE problem_id IS NOT NULL
             UNION ALL
             SELECT workspace_id, result_id, problem_id, false AS seen FROM problem_absence)
            """;
}
