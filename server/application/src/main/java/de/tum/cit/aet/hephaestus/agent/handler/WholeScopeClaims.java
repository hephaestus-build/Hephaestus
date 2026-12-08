package de.tum.cit.aet.hephaestus.agent.handler;

import de.tum.cit.aet.hephaestus.agent.handler.candidate.Candidate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Words with which a result speaks for the whole of what it judges: a universal ("every element", "each button", "all
 * screens", "the only control", "the design's one button", "fully labelled") or an absence ("no element lacks a label",
 * "nothing else is interactive", "free of"). Only a whole capture can show such a claim. "The Borrow button has the
 * label Borrow" speaks for one element and stays bounded to what its citation shows. This is a short list of markers,
 * not a reading of the prose, as {@link AbsenceClaims} is.
 *
 * <p>A clause that states what the review did not establish is a limit of the review, not a claim, but only when that
 * statement comes before every marker in the clause: "all tests pass, not that the review ran them" still claims all
 * tests. Inline code ({@code `None`}) and hyphen compounds ("no-op", "all-in-one") are not markers.
 *
 * <p>The markers read the words, not the practice's criterion. A Met worded only about the elements it cites is not a
 * claim about the rest, so it stays admissible on a partial capture; the review prompt asks for that wording or for
 * Could not determine.
 */
final class WholeScopeClaims {

    private static final String SPACE = "[ \\t\\r\\n\\u00A0]+";

    static final String UNIVERSAL =
            words("every|everything|everywhere|everyone|everybody|each|all|always|any|anything|anywhere|anyone|"
                            + "anybody|throughout|consistently|whole|entire|entirely|completely|fully|only|sole|solely")
                    + "|(?:(?<![-\\w])(?:the|its|their)|['\\u2019]s)" + SPACE + "(?:one|single)(?![-\\w])(?!" + SPACE
                    + "of\\b)";

    static final String ABSENCE =
            words("no|none|nothing|nowhere|nobody|never|neither|nor|without|lacks?|lacking|missing|absent|zero|"
                    + "free" + SPACE + "of|not" + SPACE + "(?:a" + SPACE + "single|any|one)");

    /** Where a clause ends, as for absences, and before a ", which" that comments on what came before it. */
    private static final Pattern CLAUSES =
            Pattern.compile(AbsenceClaims.CLAUSE_END + "|," + SPACE + "(?=which" + SPACE + ")");

    private static final Pattern CODE = Pattern.compile("`[^`\\r\\n]*`");
    private static final Pattern UNIVERSALS = compile(UNIVERSAL);
    private static final Pattern ABSENCES = compile(ABSENCE);
    private static final Pattern DISCLAIMS = compile(AbsenceClaims.DISCLAIMER);

    /** About how many characters of a clause a refusal quotes. */
    static final int QUOTED = 120;

    private WholeScopeClaims() {}

    /** A marker word, never part of a hyphen compound or of a longer word. */
    private static String words(String alternatives) {
        return "(?<![-\\w])(?:" + alternatives + ")(?![-\\w])";
    }

    private static Pattern compile(String marker) {
        return Pattern.compile(marker, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** The marker word with which a Met speaks for the whole, and its clause, quoted to about {@link #QUOTED} chars. */
    record Claim(String marker, String clause) {}

    /** The first clause of the texts that a Met shows a reader that speaks for the whole of what it judges, or null. */
    static @Nullable Claim claim(Candidate candidate) {
        for (var text : texts(candidate)) {
            var claim = claim(text);
            if (claim != null) return claim;
        }
        return null;
    }

    static @Nullable Claim claim(String text) {
        for (var clause : CLAUSES.split(CODE.matcher(text).replaceAll("`…`"))) {
            var disclaimer = DISCLAIMS.matcher(clause);
            int limit = disclaimer.find() ? disclaimer.start() : clause.length();
            var marker = earlier(first(UNIVERSALS, clause, limit), first(ABSENCES, clause, limit));
            if (marker != null) return new Claim(marker.group(), quoted(clause, marker.start()));
        }
        return null;
    }

    /** The first match of {@code marker} that starts before {@code limit}, or null. */
    private static @Nullable MatchResult first(Pattern marker, String clause, int limit) {
        var matcher = marker.matcher(clause);
        return matcher.find() && matcher.start() < limit ? matcher.toMatchResult() : null;
    }

    private static @Nullable MatchResult earlier(@Nullable MatchResult one, @Nullable MatchResult other) {
        if (one == null) return other;
        return other != null && other.start() < one.start() ? other : one;
    }

    /** The clause, or about {@link #QUOTED} characters of it around the marker at {@code at}. */
    private static String quoted(String clause, int at) {
        if (clause.strip().length() <= QUOTED) return clause.strip();
        int from = Math.max(0, Math.min(at - QUOTED / 3, clause.length() - QUOTED));
        int to = Math.min(clause.length(), from + QUOTED);
        return (from > 0 ? "…" : "") + clause.substring(from, to).strip() + (to < clause.length() ? "…" : "");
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
