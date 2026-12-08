package de.tum.cit.aet.hephaestus.agent.handler;

import de.tum.cit.aet.hephaestus.agent.handler.candidate.Candidate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Words with which a result speaks for the whole of what it judges: a universal ("every element", "each button", "all
 * screens", "the only control", "the design's one button") or an absence ("no element lacks a label", "nothing else is
 * interactive"). Only a whole capture can show such a claim. "The Borrow button has the label Borrow" speaks for one
 * element and stays bounded to what its citation shows. This is a short list of markers, not a reading of the prose, as
 * {@link AbsenceClaims} is. A clause that states what the review did not establish is a limit of the review, not a
 * claim, and clauses end as they end there.
 *
 * <p>The markers read the words, not the practice's criterion. A Met worded only about the elements it cites is not a
 * claim about the rest, so it stays admissible on a partial capture; the review prompt asks for that wording or for
 * Could not determine.
 */
final class WholeScopeClaims {

    static final String UNIVERSAL =
            "\\b(?:every|everything|everywhere|each|all|always|any|anything|throughout|consistently|whole|entire|"
                    + "only|sole|solely)\\b|(?:\\b(?:the|its|their)|['\\u2019]s)[ \\t\\r\\n\\u00A0]+(?:one|single)\\b"
                    + "(?![ \\t\\r\\n\\u00A0]+of\\b)";

    static final String ABSENCE =
            "\\b(?:no|none|nothing|nowhere|never|neither|nor|without|lacks?|lacking|missing|absent)\\b|"
                    + "\\bnot[ \\t\\r\\n\\u00A0]+(?:a[ \\t\\r\\n\\u00A0]+single|any|one)\\b";

    private static final Pattern UNIVERSALS = compile(UNIVERSAL);
    private static final Pattern ABSENCES = compile(ABSENCE);
    private static final Pattern DISCLAIMS = compile(AbsenceClaims.DISCLAIMER);
    private static final Pattern CLAUSES = Pattern.compile(AbsenceClaims.CLAUSE_END);

    private WholeScopeClaims() {}

    private static Pattern compile(String marker) {
        return Pattern.compile(marker, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** Whether any text that a Met shows a reader speaks for the whole of what it judges. */
    static boolean claimed(Candidate candidate) {
        return texts(candidate).stream().anyMatch(WholeScopeClaims::claimed);
    }

    static boolean claimed(String text) {
        return Arrays.stream(CLAUSES.split(text))
                .anyMatch(clause -> !DISCLAIMS.matcher(clause).find()
                        && (UNIVERSALS.matcher(clause).find()
                                || ABSENCES.matcher(clause).find()));
    }

    private static List<String> texts(Candidate candidate) {
        var texts = new ArrayList<String>();
        texts.add(candidate.summary());
        texts.add(candidate.explanation());
        var example = candidate.example();
        if (example != null) texts.add(example.note());
        return texts;
    }
}
