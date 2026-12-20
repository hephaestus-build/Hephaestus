package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.Candidate;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Words with which a problem's summary states a part of the work that the review did not check: "the limit is
 * unverified for 38 of 40 connectors", "I did not read the other transports". A problem is a defect that the review
 * read and confirmed. A part that it did not check is a limit of the review, never a claim about the work, so such a
 * problem is withheld. This is a short list of markers, not a reading of the prose, as {@link AbsenceClaims} is.
 *
 * <p>Only the summary counts: it is what the problem claims. The explanation of a confirmed defect may name what the
 * review did not read. A word such as "unverified" or "not checked" also describes code ("the signature is not
 * verified"), so it is a marker only beside how much of the work it covers ("for 38 of 40 connectors", "the
 * remaining") or a claim that it qualifies, and never when it names an actor other than the review ("not verified by
 * the handler"). {@code pi-session-reads.ts} holds the same markers, so the runner refuses the problem before
 * admission withholds it.
 */
final class UnconfirmedProblems {

    static final List<String> MARKERS = List.of(
            "\\b(?:I|we)\\b[^.;]{0,30}?(?:\\b(?:did|could|have)(?: not|n['\\u2019]t)|\\bcannot"
                    + "|\\bcan['\\u2019]t|\\b(?:was|were|am) (?:not able|unable) to) (?:yet )?(?:\\w+ )?(?:read"
                    + "|open|verify|confirm|check|inspect|examine|settle|tell|determine|establish|trace)\\b",
            "\\b(?:claims?|statements?|guarantees?)\\b[^.;]{0,60}\\b(?:is|are|remains?|was"
                    + "|were) (?:still )?(?:unverified|unconfirmed|unsettled|unchecked"
                    + "|not (?:yet )?(?:been )?(?:verified|confirmed|settled|checked"
                    + "|established))\\b(?! by (?!(?:this|the) review\\b|me\\b|us\\b))",
            "^(?=[\\s\\S]*?\\b(?:unverified|unconfirmed|unchecked|unread|unsettled|unexamined"
                    + "|uninspected|not (?:yet )?(?:been )?(?:verified|confirmed|checked|settled|read|opened"
                    + "|inspected|examined|established|traced)|could(?: not|n['\\u2019]t) be (?:verified"
                    + "|confirmed|checked|settled|read|opened|inspected|examined|established"
                    + "|determined))\\b(?! by (?!(?:this|the) review\\b|me\\b"
                    + "|us\\b)))(?=[\\s\\S]*?(?:\\b\\d+ (?:of|out of) (?:the |its |all )?\\d+\\b"
                    + "|\\bremaining\\b|\\bthe rest\\b|\\bat this (?:head|commit|revision)\\b|\\b(?:in"
                    + "|by) (?:this|the) review\\b|\\bby (?:me|us)\\b))");

    private static final List<Pattern> PATTERNS = MARKERS.stream()
            .map(marker -> Pattern.compile(marker, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE))
            .toList();
    private static final Pattern CLAUSES = Pattern.compile(AbsenceClaims.CLAUSE_END);

    private UnconfirmedProblems() {}

    /** The first problem, by its position, whose summary states a part that the review did not check, and the clause. */
    record Unconfirmed(int problem, String clause) {}

    static @Nullable Unconfirmed first(Candidate candidate) {
        var problems = candidate.problems();
        for (int index = 0; index < problems.size(); index++) {
            var clause = clause(problems.get(index).summary());
            if (clause != null) return new Unconfirmed(index, clause);
        }
        return null;
    }

    /** The clause of a summary that states a part that the review did not check, or null. */
    static @Nullable String clause(String summary) {
        for (var clause : CLAUSES.split(summary)) {
            if (PATTERNS.stream().anyMatch(pattern -> pattern.matcher(clause).find())) return clause.strip();
        }
        return null;
    }
}
