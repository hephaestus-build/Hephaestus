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
 * <p>A marker is a word between characters that are not letters or digits, so emphasis ("_every_"), inline code
 * ("`all`") and a hyphen ("fully-labelled") do not hide it. Only the compounds "no-op" and "all-in-…", such as
 * "all-in-one", are not markers. A false refusal is the safe side: the correction can bound the claim.
 *
 * <p>A statement of what the review did not establish is a limit of the review, not a claim. It skips only a marker
 * that comes after it in its own segment, and a segment ends at a comma and before "and", "so", "but", "then", "yet" or
 * "while": "the review did not inspect the footer and every other button is labelled" still claims every other button.
 *
 * <p>The markers read the words, not the practice's criterion. A Met worded only about the elements it cites is not a
 * claim about the rest, so it stays admissible on a partial capture; the review prompt asks for that wording or for
 * Could not determine.
 */
final class WholeScopeClaims {

    private static final String SPACE = "[ \\t\\r\\n\\u00A0]+";

    /** Not a letter or a digit before or after a marker word. */
    private static final String BEFORE = "(?<![\\p{L}\\p{N}])";

    private static final String AFTER = "(?![\\p{L}\\p{N}])";

    static final String UNIVERSAL = words("every|everything|everywhere|everyone|everybody|each|all(?!-in-)|always|any"
                    + "|anything|anywhere|anyone|anybody|throughout|consistently|whole|entire|entirely|completely|fully"
                    + "|only|sole|solely")
            + "|(?:" + BEFORE + "(?:the|its|their)|'s)" + SPACE + "(?:one|single)" + AFTER + "(?!" + SPACE + "of"
            + AFTER + ")";

    static final String ABSENCE = words("no(?!-op" + AFTER + ")|none|nothing|nowhere|nobody|never|neither|nor|without"
            + "|lacks?|lacking|missing|absent|zero|free" + SPACE + "of|not" + SPACE + "(?:a" + SPACE
            + "single|any|one)");

    /**
     * Where a clause ends, as for absences, and at every comma and joining word, so a disclaimer reaches no further than
     * its own segment.
     */
    private static final Pattern SEGMENTS = Pattern.compile(AbsenceClaims.CLAUSE_END + "|,[ \\t\\r\\n\\u00A0]*|" + SPACE
            + "(?i:and|so|but|then|yet|while)(?=[ \\t\\r\\n\\u00A0])");

    /** Typographic apostrophes, read as the plain one: "didn’t" disclaims as "didn't" does. */
    private static final Pattern APOSTROPHES = Pattern.compile("[\\u2018\\u2019\\u02BC]");

    private static final Pattern UNIVERSALS = compile(UNIVERSAL);
    private static final Pattern ABSENCES = compile(ABSENCE);
    private static final Pattern DISCLAIMS = compile(AbsenceClaims.DISCLAIMER);

    /** About how many characters of a clause a refusal quotes. */
    static final int QUOTED = 120;

    private WholeScopeClaims() {}

    /** A marker word, never part of a longer word or number. */
    private static String words(String alternatives) {
        return BEFORE + "(?:" + alternatives + ")" + AFTER;
    }

    private static Pattern compile(String marker) {
        return Pattern.compile(marker, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** The marker word with which a Met speaks for the whole, and its segment, quoted to about {@link #QUOTED} chars. */
    record Claim(String marker, String clause) {}

    /** The first segment of the texts that a Met shows a reader that speaks for the whole of what it judges, or null. */
    static @Nullable Claim claim(Candidate candidate) {
        for (var text : texts(candidate)) {
            var claim = claim(text);
            if (claim != null) return claim;
        }
        return null;
    }

    static @Nullable Claim claim(String text) {
        for (var segment : SEGMENTS.splitAsStream(APOSTROPHES.matcher(text).replaceAll("'"))
                .toList()) {
            var disclaimer = DISCLAIMS.matcher(segment);
            int limit = disclaimer.find() ? disclaimer.start() : segment.length();
            var marker = earlier(first(UNIVERSALS, segment, limit), first(ABSENCES, segment, limit));
            if (marker != null) return new Claim(marker.group(), quoted(segment, marker.start(), marker.end()));
        }
        return null;
    }

    /** The first match of {@code marker} that starts before {@code limit}, or null. */
    private static @Nullable MatchResult first(Pattern marker, String segment, int limit) {
        var matcher = marker.matcher(segment);
        return matcher.find() && matcher.start() < limit ? matcher.toMatchResult() : null;
    }

    private static @Nullable MatchResult earlier(@Nullable MatchResult one, @Nullable MatchResult other) {
        if (one == null) return other;
        return other != null && other.start() < one.start() ? other : one;
    }

    /**
     * The segment, or about {@link #QUOTED} characters of it around the marker from {@code at} to {@code end}. A cut
     * falls on whitespace, or else at the marker itself, so it never splits a word or a surrogate pair.
     */
    private static String quoted(String segment, int at, int end) {
        if (segment.strip().length() <= QUOTED) return segment.strip();
        int from = Math.max(0, Math.min(at - QUOTED / 3, segment.length() - QUOTED));
        int to = Math.min(segment.length(), Math.max(end, from + QUOTED));
        if (from > 0 && !blank(segment.charAt(from - 1))) {
            int space = from;
            while (space < at && !blank(segment.charAt(space))) space += 1;
            from = space < at ? space + 1 : at;
        }
        if (to < segment.length() && !blank(segment.charAt(to))) {
            int space = to - 1;
            while (space >= end && !blank(segment.charAt(space))) space -= 1;
            to = space >= end ? space : end;
        }
        return (from > 0 ? "…" : "") + segment.substring(from, to).strip() + (to < segment.length() ? "…" : "");
    }

    private static boolean blank(char character) {
        return Character.isWhitespace(character) || character == '\u00A0';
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
