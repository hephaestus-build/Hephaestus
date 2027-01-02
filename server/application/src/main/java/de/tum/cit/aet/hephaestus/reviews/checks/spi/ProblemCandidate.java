package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A problem that a workflow names, before the server admits it.
 *
 * @param known the stored problem of this item that the workflow says it sees again, when it names one
 */
public record ProblemCandidate(
        int position,
        @Nullable String key,
        Severity severity,
        String summary,
        String explanation,
        List<EvidenceCitation> citations,
        ClaimBasis basis,
        @Nullable String nextStep,
        @Nullable UUID known) {
    public ProblemCandidate {
        citations = List.copyOf(citations);
    }

    /** A problem that the workflow does not tie to a stored one. */
    public ProblemCandidate(
            int position,
            @Nullable String key,
            Severity severity,
            String summary,
            String explanation,
            List<EvidenceCitation> citations,
            ClaimBasis basis,
            @Nullable String nextStep) {
        this(position, key, severity, summary, explanation, citations, basis, nextStep, null);
    }
}
