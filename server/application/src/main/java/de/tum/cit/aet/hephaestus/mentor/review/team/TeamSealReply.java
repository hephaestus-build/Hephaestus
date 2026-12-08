package de.tum.cit.aet.hephaestus.mentor.review.team;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The check of what the model wrote for a seal post (RV3 V25). The model's output is untrusted: a reply passes only
 * with the exact shape, at least one citation, and only citations of results that the packet holds. Its text names
 * no member and grades nothing, because every current member reads it in the shared discussion.
 */
public final class TeamSealReply {

    /** At most this many code points of body, the bound that a member's own message has. */
    static final int MAX_BODY = 4_000;

    static final int MAX_CITATIONS = 8;

    private static final Set<String> FIELDS = Set.of("body", "citations");

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** Words that rate the team or its work. Feedback says what to improve and why, never how good someone is. */
    private static final Pattern GRADE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:grade[sd]?|grading|score[sd]?|scoring|ratings?|rated|rank(?:s|ed|ing)?|leaderboard"
                    + "|percentile)(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** What may stand between the words of a name: spacing of any kind, an underscore, a dot or a hyphen. */
    private static final String SEPARATOR = "[\\s\\p{Z}_.\\-]";

    private static final Pattern WORDS = Pattern.compile(SEPARATOR + "+");

    private TeamSealReply() {}

    public sealed interface Checked permits Accepted, Refused {}

    /** @param citations the cited results, each once, in the order the model gave */
    public record Accepted(String body, List<UUID> citations) implements Checked {
        public Accepted {
            citations = List.copyOf(citations);
        }

        @Override
        public String toString() {
            return "TeamSealReply.Accepted[citations=" + citations.size() + "]";
        }
    }

    public record Refused(Reason reason) implements Checked {}

    /** Why a reply was refused. A code for the record and the metrics; the text of the reply is never kept. */
    public enum Reason {
        MALFORMED,
        NO_CITATION,
        UNKNOWN_CITATION,
        MEMBER_NAME,
        GRADE_WORD
    }

    /**
     * @param memberNames every name of every current member, display name and login, which the text must not hold as a
     *     whole word
     */
    public static Checked check(
            ObjectMapper mapper, String output, TeamSealPacket packet, Collection<String> memberNames) {
        JsonNode reply;
        try {
            reply = mapper.readTree(output);
        } catch (JacksonException notJson) {
            return new Refused(Reason.MALFORMED);
        }
        if (!reply.isObject() || !FIELDS.equals(Set.copyOf(reply.propertyNames()))) {
            return new Refused(Reason.MALFORMED);
        }
        var bodyNode = reply.get("body");
        var citationNodes = reply.get("citations");
        if (!bodyNode.isString() || !citationNodes.isArray() || citationNodes.size() > MAX_CITATIONS) {
            return new Refused(Reason.MALFORMED);
        }
        String body = bodyNode.asString();
        if (body.isBlank()
                || body.codePointCount(0, body.length()) > MAX_BODY
                || body.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8.newEncoder().canEncode(body)) {
            return new Refused(Reason.MALFORMED);
        }
        var cited = new LinkedHashSet<UUID>();
        for (var node : citationNodes) {
            if (!node.isString() || !UUID_TEXT.matcher(node.asString()).matches()) {
                return new Refused(Reason.MALFORMED);
            }
            cited.add(UUID.fromString(node.asString()));
        }
        if (cited.isEmpty()) return new Refused(Reason.NO_CITATION);
        if (!packet.citable().containsAll(cited)) return new Refused(Reason.UNKNOWN_CITATION);
        if (namesAMember(body, memberNames)) return new Refused(Reason.MEMBER_NAME);
        if (GRADE.matcher(body).find()) return new Refused(Reason.GRADE_WORD);
        return new Accepted(body, new ArrayList<>(cited));
    }

    /**
     * Whether the text names a current member. A missed name reaches the whole team, so the check leans to refusing:
     *
     * <ul>
     *   <li>each whole name or login, in any case, with any separator or none between its words ("Alice Smith",
     *       "alice-smith", "AliceSmith");
     *   <li>each word of a longer name as a name is written, capitalized ("Alice's section", "Smith's map"). The same
     *       word in lower case is an ordinary word, so a member named "Will Turner" does not refuse every "will".
     * </ul>
     *
     * A one-letter name or word would match too much to mean a name.
     */
    private static boolean namesAMember(String body, Collection<String> memberNames) {
        for (String name : memberNames) {
            var words = WORDS.splitAsStream(name.strip())
                    .filter(word -> !word.isEmpty())
                    .toList();
            if (words.isEmpty()
                    || String.join("", words)
                                    .codePointCount(0, String.join("", words).length())
                            < 2) {
                continue;
            }
            var whole = words.stream().map(Pattern::quote).collect(Collectors.joining(SEPARATOR + "*"));
            if (wholeWord(whole, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(body)
                    .find()) return true;
            if (words.size() < 2) continue;
            for (String word : words) {
                if (word.codePointCount(0, word.length()) < 2) continue;
                int first = word.codePointAt(0);
                String capitalized = new StringBuilder()
                        .appendCodePoint(Character.toUpperCase(first))
                        .append(word.substring(Character.charCount(first)))
                        .toString();
                if (wholeWord(Pattern.quote(capitalized), 0).matcher(body).find()) return true;
            }
        }
        return false;
    }

    private static Pattern wholeWord(String pattern, int flags) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + pattern + "(?![\\p{L}\\p{N}])", flags);
    }
}
