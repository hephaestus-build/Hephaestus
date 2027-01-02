package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import de.tum.cit.aet.hephaestus.platform.web.StorableText;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The check of the words that the session wrote. They are untrusted: they pass only with at least one citation, and only
 * with citations of results that the model read. The text grades nothing, because everybody who opens the board reads it.
 */
public final class BoardFeedbackReply {
    static final int MAX_BODY = 4_000;

    /** Words that rate the board or its work. Feedback says what to improve and why, never how good somebody is. */
    private static final Pattern GRADE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:grade[sd]?|grading|score[sd]?|scoring|ratings?|rated|rank(?:s|ed|ing)?|leaderboard"
                    + "|percentile)(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private BoardFeedbackReply() {}

    public sealed interface Checked {}

    public record Accepted(String body, Set<UUID> citations) implements Checked {
        public Accepted {
            citations = Set.copyOf(citations);
        }

        @Override
        public String toString() {
            return "Accepted[citations=" + citations.size() + "]";
        }
    }

    /** Why the words are not stored. */
    public enum Refused implements Checked {
        TEXT_INVALID,
        NO_CITATION,
        UNKNOWN_CITATION,
        GRADE_WORD
    }

    public static Checked check(String body, List<String> cited, Set<UUID> citable) {
        if (body.isBlank() || body.codePointCount(0, body.length()) > MAX_BODY || !StorableText.isStorable(body))
            return Refused.TEXT_INVALID;
        if (cited.isEmpty()) return Refused.NO_CITATION;
        var ids = new LinkedHashSet<UUID>();
        for (var one : cited) {
            try {
                ids.add(UUID.fromString(one));
            } catch (IllegalArgumentException malformed) {
                return Refused.UNKNOWN_CITATION;
            }
        }
        if (!citable.containsAll(ids)) return Refused.UNKNOWN_CITATION;
        return grades(body) ? Refused.GRADE_WORD : new Accepted(body, ids);
    }

    static boolean grades(String text) {
        return GRADE.matcher(text).find();
    }
}
