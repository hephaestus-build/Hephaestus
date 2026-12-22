package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.Candidate;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateProblem;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * A problem that states a part of the work that the review did not read, not a defect that it confirmed. The rule and
 * its two signals are in {@code docs/contributor/practice-review-pipeline.mdx}, which this class and
 * {@code pi-session-reads.ts} implement with the same markers.
 */
final class UnconfirmedProblems {

    static final List<String> SUMMARY_MARKERS = List.of(
            "\\b(?:I|we)\\b[^.;]{0,30}?(?:\\b(?:did|could|have)(?: not|n['\\u2019]t)|\\bcannot"
                    + "|\\bcan['\\u2019]t|\\b(?:was|were|am) (?:not able"
                    + "|unable) to) (?:yet )?(?:\\w+ )?(?:read|open|verify|confirm|check|inspect|examine"
                    + "|settle|tell|determine|establish|trace)\\b",
            "\\b(?:claims?|statements?|guarantees?)\\b[^.;]{0,60}\\b(?:is|are|remains?|was"
                    + "|were) (?:still )?(?:unverified|unconfirmed|unsettled"
                    + "|not (?:yet )?(?:been )?(?:verified|confirmed|settled"
                    + "|established))\\b(?! by (?!(?:this|the) review\\b|me\\b|us\\b))",
            "^(?=[\\s\\S]*?\\b(?:unverified|unconfirmed|unread|unsettled|unexamined|uninspected"
                    + "|not (?:yet )?(?:been )?(?:verified|confirmed|settled|read|opened|inspected|examined"
                    + "|established|traced)|could(?: not|n['\\u2019]t) be (?:verified|confirmed|settled|read"
                    + "|opened|inspected|examined|established|determined))\\b(?! by (?!(?:this|the) review\\b"
                    + "|me\\b|us\\b)))(?=[\\s\\S]*?(?:\\b\\d+ (?:of|out of) (?:the |its |all )?\\d+\\b"
                    + "|\\bremaining\\b|\\bthe rest\\b|\\bat this (?:head|commit|revision)\\b|\\b(?:in"
                    + "|by) (?:this|the) review\\b|\\bby (?:me|us)\\b))");

    static final List<String> UNREAD_MARKERS = List.of(
            "\\b(?:was|were)(?: not|n['\\u2019]t) (?:yet )?(?:read|opened"
                    + "|inspected)\\b(?! by (?!(?:this|the) review\\b|me\\b|us\\b))",
            "\\b(?:has|have|had)(?: not|n['\\u2019]t) (?:yet )?(?:been )?(?:read|opened"
                    + "|inspected)\\b(?! by (?!(?:this|the) review\\b|me\\b|us\\b))",
            "\\b(?:I|we|this review|the review|this session|the session)\\b[^.;]{0,20}?\\b(?:did"
                    + "|could)(?: not|n['\\u2019]t) (?:yet )?(?:\\w+ )?(?:read|open|inspect)\\b",
            "\\bleft (?:unread|unopened|uninspected)\\b");

    private static final List<Pattern> SUMMARY = compile(SUMMARY_MARKERS);
    private static final List<Pattern> UNREAD = compile(UNREAD_MARKERS);
    private static final Pattern CLAUSES = Pattern.compile(AbsenceClaims.CLAUSE_END);

    private UnconfirmedProblems() {}

    /** The first problem, by its position, that states a part that the review did not read, and its clause. */
    record Unconfirmed(int problem, String clause) {}

    static @Nullable Unconfirmed first(Candidate candidate) {
        var problems = candidate.problems();
        for (int index = 0; index < problems.size(); index++) {
            CandidateProblem problem = problems.get(index);
            var clause = clause(problem.summary(), problem.explanation());
            if (clause != null) return new Unconfirmed(index, clause);
        }
        return null;
    }

    /** The clause of the summary that states the part, if the explanation says the review did not read it; or null. */
    static @Nullable String clause(String summary, String explanation) {
        if (UNREAD.stream().noneMatch(pattern -> pattern.matcher(explanation).find())) return null;
        for (var clause : CLAUSES.split(summary, -1)) {
            if (SUMMARY.stream().anyMatch(pattern -> pattern.matcher(clause).find())) return clause.strip();
        }
        return null;
    }

    private static List<Pattern> compile(List<String> markers) {
        return markers.stream()
                .map(marker -> Pattern.compile(marker, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE))
                .toList();
    }
}
