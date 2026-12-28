package de.tum.cit.aet.hephaestus.mentor.review.board;

import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Path;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Rule;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The check of what the model wrote as board feedback (RV3 V25). The model's output is untrusted: a reply passes only
 * with the exact shape, at least one citation, and only citations of results that the packet holds. Its text
 * grades nothing, because everybody who opens the board reads it.
 */
public final class BoardFeedbackReply {

    static final int MAX_BODY = 4_000;

    static final int MAX_CITATIONS = 8;

    static final Set<String> FIELDS = Set.of("body", "citations");

    /** One id as the reply writes it: canonical, in lower case. */
    static final Pattern UUID_TEXT = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** Words that rate the board or its work. Feedback says what to improve and why, never how good someone is. */
    private static final Pattern GRADE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:grade[sd]?|grading|score[sd]?|scoring|ratings?|rated|rank(?:s|ed|ing)?|leaderboard"
                    + "|percentile)(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private BoardFeedbackReply() {}

    public sealed interface Checked permits Accepted, Refused {}

    /** The checked body and its citations in the order the model gave. */
    public record Accepted(String body, List<UUID> citations) implements Checked {
        public Accepted {
            citations = List.copyOf(citations);
        }

        @Override
        public String toString() {
            return "BoardFeedbackReply.Accepted[citations=" + citations.size() + "]";
        }
    }

    /** @param shape where and how a malformed reply breaks the tool's shape; set exactly for {@code MALFORMED} */
    public record Refused(Reason reason, @Nullable ReplyShape shape) implements Checked {
        public Refused {
            shaped(reason, shape);
        }

        /** A reply of the tool's shape that a later check refused. */
        public Refused(Reason reason) {
            this(reason, null);
        }

        static Refused malformed(Path path, Rule rule) {
            return new Refused(Reason.MALFORMED, new ReplyShape(path, rule));
        }
    }

    /** Throws when a refusal's shape is not set exactly for {@link Reason#MALFORMED}. */
    static void shaped(Reason reason, @Nullable ReplyShape shape) {
        if ((reason == Reason.MALFORMED) != (shape != null)) {
            throw new IllegalArgumentException("A refusal has a shape exactly when it is MALFORMED");
        }
    }

    /** Why a reply was refused. A code for the record and the metrics; the text of the reply is never kept. */
    public enum Reason {
        MALFORMED,
        NO_CITATION,
        UNKNOWN_CITATION,
        GRADE_WORD
    }

    public static Checked check(ObjectMapper mapper, String output, BoardFeedbackPacket packet) {
        JsonNode reply;
        try {
            reply = mapper.readTree(output);
        } catch (JacksonException notJson) {
            return Refused.malformed(Path.REPLY, Rule.NOT_JSON);
        }
        if (!reply.isObject()) return Refused.malformed(Path.REPLY, Rule.WRONG_TYPE);
        var fields = new HashSet<>(reply.propertyNames());
        if (!FIELDS.equals(fields)) return Refused.malformed(Path.REPLY, keysRule(fields, FIELDS));
        var bodyNode = reply.get("body");
        var citationNodes = reply.get("citations");
        if (!bodyNode.isString()) return Refused.malformed(Path.BODY, Rule.WRONG_TYPE);
        String body = bodyNode.asString();
        var bodyRule = textRule(body, MAX_BODY);
        if (bodyRule != null) return Refused.malformed(Path.BODY, bodyRule);
        var cited = ids(citationNodes);
        if (cited == null) return Refused.malformed(Path.CITATIONS, idsRule(citationNodes));
        if (cited.isEmpty()) return new Refused(Reason.NO_CITATION);
        if (!packet.citable().containsAll(cited)) return new Refused(Reason.UNKNOWN_CITATION);
        var wording = wording(body);
        if (wording != null) return new Refused(wording);
        return new Accepted(body, List.copyOf(cited));
    }

    /** One canonical id, or null. */
    static @Nullable UUID id(@Nullable JsonNode node) {
        return node != null
                        && node.isString()
                        && UUID_TEXT.matcher(node.asString()).matches()
                ? UUID.fromString(node.asString())
                : null;
    }

    /** Canonical ids, each once and at most {@link #MAX_CITATIONS}; null for anything else ({@link #idsRule}). */
    static @Nullable Set<UUID> ids(@Nullable JsonNode values) {
        if (values == null || !values.isArray() || values.size() > MAX_CITATIONS) return null;
        var ids = new LinkedHashSet<UUID>();
        for (var value : values) {
            var id = id(value);
            if (id == null) return null;
            ids.add(id);
        }
        return ids;
    }

    /** The rule that values break when {@link #ids} reads none from them. */
    static Rule idsRule(@Nullable JsonNode values) {
        if (values == null || !values.isArray()) return Rule.WRONG_TYPE;
        return values.size() > MAX_CITATIONS ? Rule.OUT_OF_RANGE : Rule.WRONG_FORM;
    }

    /** The rule of an object whose keys are not {@code expected}: an unknown key comes before a missing one. */
    static Rule keysRule(Set<String> keys, Set<String> expected) {
        return expected.containsAll(keys) ? Rule.MISSING_KEY : Rule.UNKNOWN_KEY;
    }

    /** Not blank, within {@code max} code points, and stored as it is: no NUL and no unpaired surrogate. */
    static boolean storable(String text, int max) {
        return textRule(text, max) == null;
    }

    /** The rule that text breaks when it is not {@link #storable}, or null when it is. */
    static @Nullable Rule textRule(String text, int max) {
        if (text.isBlank()) return Rule.WRONG_FORM;
        if (text.codePointCount(0, text.length()) > max) return Rule.OUT_OF_RANGE;
        return StorableText.isStorable(text) ? null : Rule.WRONG_FORM;
    }

    /** Why the text may not reach the board, or null: it grades. */
    static @Nullable Reason wording(String text) {
        return GRADE.matcher(text).find() ? Reason.GRADE_WORD : null;
    }
}
