package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealLoop.ChoiceDropped;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealLoop.ChoicePoint;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Path;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape.Rule;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamGuidanceChange;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The check of what the model wrote for a seal post (RV3 V25). The model's output is untrusted: a reply passes only
 * with the exact shape, at least one citation, and only citations of results that the packet holds. Its text names
 * no member and grades nothing, because every current member reads it in the shared discussion. The optional parts
 * fail alone: a choice or a guidance change that fails its check is dropped, a due revisit is refused, and the body
 * goes out without it. Revisits that are no list, or that do not name a due decision once, refuse the whole reply.
 */
public final class TeamSealReply {

    /** At most this many code points of body, the bound that a member's own message has. */
    static final int MAX_BODY = 4_000;

    static final int MAX_CITATIONS = 8;

    /** The fields of a reply, each required, beside the optional {@link #GUIDANCE}. */
    static final Set<String> FIELDS = Set.of("body", "citations", "choice", "revisits");

    /** A reply may also change the team's guidance; without the field it changes none. */
    static final String GUIDANCE = "guidance";

    /** One id as the reply writes it: canonical, in lower case. */
    static final Pattern UUID_TEXT = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** Words that rate the team or its work. Feedback says what to improve and why, never how good someone is. */
    private static final Pattern GRADE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:grade[sd]?|grading|score[sd]?|scoring|ratings?|rated|rank(?:s|ed|ing)?|leaderboard"
                    + "|percentile)(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** What may stand between the words of a name: spacing of any kind, an underscore, a dot or a hyphen. */
    private static final String SEPARATOR = "[\\s\\p{Z}_.\\-]";

    private static final Pattern WORDS = Pattern.compile(SEPARATOR + "+");

    private TeamSealReply() {}

    /**
     * The names that a reply may not hold: each current member's display names (the account's and each provider's) and
     * provider logins.
     */
    public record MemberNames(Set<String> displayNames, Set<String> logins) {
        public MemberNames {
            displayNames = Set.copyOf(displayNames);
            logins = Set.copyOf(logins);
        }

        Set<String> all() {
            var all = new LinkedHashSet<String>(displayNames);
            all.addAll(logins);
            return all;
        }

        @Override
        public String toString() {
            return "TeamSealReply.MemberNames[displayNames=" + displayNames.size() + ", logins=" + logins.size() + "]";
        }
    }

    public sealed interface Checked permits Accepted, Refused {}

    /**
     * @param citations the cited results, each once, in the order the model gave
     * @param choice the one optional choice point, null for none
     * @param droppedChoice why the check dropped the reply's choice, null when the reply offered none or it passed
     * @param revisits the revisits that passed
     * @param refusedRevisits the due revisits that were missing or did not pass; another call may write them (V53)
     * @param guidance one change of the team's guidance for each entry of the reply: a revise or retire, at most one for
     *     each practice that the review assessed, or the reason that the check left the entry out
     */
    public record Accepted(
            String body,
            List<UUID> citations,
            @Nullable ChoicePoint choice,
            @Nullable ChoiceDropped droppedChoice,
            List<TeamSealLoop.Revisit> revisits,
            List<TeamSealLoop.RevisitRefusal> refusedRevisits,
            List<TeamGuidanceChange> guidance)
            implements Checked {
        public Accepted {
            if (choice != null && droppedChoice != null) {
                throw new IllegalArgumentException("A reply keeps its choice or drops it, never both");
            }
            citations = List.copyOf(citations);
            revisits = List.copyOf(revisits);
            refusedRevisits = List.copyOf(refusedRevisits);
            guidance = List.copyOf(guidance);
        }

        @Override
        public String toString() {
            return "TeamSealReply.Accepted[citations=" + citations.size() + ", choice=" + (choice != null)
                    + ", droppedChoice=" + (droppedChoice == null ? "none" : droppedChoice.reason()) + ", revisits="
                    + revisits.size() + ", refusedRevisits=" + refusedRevisits.size() + ", guidance=" + guidance.size()
                    + "]";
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
        MEMBER_NAME,
        GRADE_WORD,
        /** A due revisit that the reply did not write. */
        MISSING,
        /** A due revisit of a decision that the budget dropped, so the call never read it. */
        LEFT_OUT,
        /** A settled claim without evidence for every part of the note (V52). */
        UNEARNED_CONCLUSION
    }

    /**
     * @param candidates the problems that leave the team a choice ({@link TeamChoices#of}); none means no prompt
     * @param memberNames every current member's display names and provider logins, which the text must not hold
     */
    public static Checked check(
            ObjectMapper mapper,
            String output,
            TeamSealPacket packet,
            List<TeamChoices.Candidate> candidates,
            MemberNames memberNames) {
        JsonNode reply;
        try {
            reply = mapper.readTree(output);
        } catch (JacksonException notJson) {
            return Refused.malformed(Path.REPLY, Rule.NOT_JSON);
        }
        if (!reply.isObject()) return Refused.malformed(Path.REPLY, Rule.WRONG_TYPE);
        var fields = new HashSet<>(reply.propertyNames());
        fields.remove(GUIDANCE);
        if (!FIELDS.equals(fields)) return Refused.malformed(Path.REPLY, keysRule(fields, FIELDS));
        var guidance = TeamSealGuidance.of(reply.get(GUIDANCE), packet, memberNames);
        if (guidance == null) return Refused.malformed(Path.GUIDANCE, Rule.WRONG_TYPE);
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
        var wording = wording(body, memberNames);
        if (wording != null) return new Refused(wording);
        // The post does not need its choice: one that fails its check is dropped alone, and the reply stands.
        var choiceRead = TeamSealLoop.choice(reply.get("choice"), candidates, packet, memberNames);
        var choice = choiceRead instanceof TeamSealLoop.ChoiceOf(var kept) ? kept : null;
        var dropped = choiceRead instanceof ChoiceDropped drop ? drop : null;
        return switch (TeamSealLoop.revisits(reply.get("revisits"), packet, memberNames)) {
            case TeamSealLoop.RevisitsRefused(var reason, var shape) -> new Refused(reason, shape);
            case TeamSealLoop.RevisitsOf(var read) ->
                new Accepted(body, new ArrayList<>(cited), choice, dropped, read.revisits(), read.refused(), guidance);
        };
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

    /** Why the text may not reach the shared discussion, or null: a member's name, or a grade. */
    static @Nullable Reason wording(String text, MemberNames memberNames) {
        if (namesAMember(text, memberNames)) return Reason.MEMBER_NAME;
        return GRADE.matcher(text).find() ? Reason.GRADE_WORD : null;
    }

    /**
     * Whether the text names a current member. A missed name reaches the whole team, so the check leans to refusing:
     *
     * <ul>
     *   <li>each whole display name or login, in any case, with any separator or none between its words ("Alice
     *       Smith", "alice-smith", "AliceSmith", "ALICE SMITH");
     *   <li>each word of a longer display name, written as a name is: capitalized or in capitals, whatever case the
     *       name is stored in ("Alice's section", "SMITH's map"). The same word in lower case is an ordinary word, so
     *       a member named "Will Turner" does not refuse every "will". A word in a script without case refuses as
     *       it is written ("山田 太郎" refuses "山田"). A login is never split, so a login such as
     *       {@code the-coder} does not refuse every "The".
     * </ul>
     *
     * A one-letter name or word would match too much to mean a name.
     */
    private static boolean namesAMember(String body, MemberNames names) {
        for (String name : names.all()) {
            var words = words(name);
            int letters = words.stream()
                    .mapToInt(word -> word.codePointCount(0, word.length()))
                    .sum();
            if (letters < 2) continue;
            var whole = words.stream().map(Pattern::quote).collect(Collectors.joining(SEPARATOR + "*"));
            if (wholeWord(whole, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(body)
                    .find()) return true;
        }
        for (String name : names.displayNames()) {
            var words = words(name);
            if (words.size() < 2) continue;
            for (String word : words) {
                if (word.codePointCount(0, word.length()) < 2) continue;
                for (String form : List.of(word, capitalized(word), word.toUpperCase(Locale.ROOT))) {
                    // A form that starts in lower case is an ordinary word: only the whole name refuses it. A word
                    // in a script without case ("山田") has no ordinary form, so it always refuses.
                    if (Character.isLowerCase(form.codePointAt(0))) continue;
                    if (wholeWord(Pattern.quote(form), 0).matcher(body).find()) return true;
                }
            }
        }
        return false;
    }

    private static List<String> words(String name) {
        return WORDS.splitAsStream(name.strip()).filter(word -> !word.isEmpty()).toList();
    }

    /** The word with its first letter in upper case and the rest in lower case, as a name starts a sentence. */
    private static String capitalized(String word) {
        int first = word.codePointAt(0);
        return new StringBuilder()
                .appendCodePoint(Character.toUpperCase(first))
                .append(word.substring(Character.charCount(first)).toLowerCase(Locale.ROOT))
                .toString();
    }

    private static Pattern wholeWord(String pattern, int flags) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + pattern + "(?![\\p{L}\\p{N}])", flags);
    }
}
