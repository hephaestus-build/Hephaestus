package de.tum.cit.aet.hephaestus.mentoring.review.board;

import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The check of the answer of the model. The answer is untrusted: it passes only with the exact shape, at least one
 * citation, and only citations of results that the model read. Its text grades nothing, because everybody who opens the
 * board reads it.
 */
public final class BoardFeedbackReply {
    static final int MAX_BODY = 4_000;

    static final int MAX_CITATIONS = 8;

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

    /** A code for the log. The text of a refused answer is never kept. */
    public enum Refused implements Checked {
        MALFORMED,
        NO_CITATION,
        UNKNOWN_CITATION,
        GRADE_WORD
    }

    public static Checked check(ObjectMapper json, String answer, Set<UUID> citable) {
        // Some models put the object in a code block.
        int from = answer.indexOf('{');
        int to = answer.lastIndexOf('}');
        if (from < 0 || to < from) return Refused.MALFORMED;
        JsonNode reply;
        try {
            reply = json.readTree(answer.substring(from, to + 1));
        } catch (JacksonException malformed) {
            return Refused.MALFORMED;
        }
        var body = reply.path("body");
        var cited = reply.path("citations");
        if (!Set.copyOf(reply.propertyNames()).equals(Set.of("body", "citations"))
                || !body.isString()
                || !cited.isArray()
                || cited.size() > MAX_CITATIONS) return Refused.MALFORMED;
        String text = body.asString();
        if (text.isBlank() || text.codePointCount(0, text.length()) > MAX_BODY || !StorableText.isStorable(text))
            return Refused.MALFORMED;
        var ids = new LinkedHashSet<UUID>();
        for (var one : cited) {
            try {
                if (!one.isString()) return Refused.MALFORMED;
                ids.add(UUID.fromString(one.asString()));
            } catch (IllegalArgumentException malformed) {
                return Refused.MALFORMED;
            }
        }
        if (ids.isEmpty()) return Refused.NO_CITATION;
        if (!citable.containsAll(ids)) return Refused.UNKNOWN_CITATION;
        return grades(text) ? Refused.GRADE_WORD : new Accepted(text, ids);
    }

    static boolean grades(String text) {
        return GRADE.matcher(text).find();
    }
}
