package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The closing loop of a seal post (RV3 § 3 D; TEAM-MENTOR § 11): the one optional choice point, and a revisit of
 * each current decision that the team recorded on an earlier version. The mentor drafts no note (V51): the team's
 * own note is the only text a decision has.
 */
public final class TeamSealLoop {
    static final int MAX_OPTION = 280;

    static final int MAX_STATEMENT = 600;

    private static final Set<String> CHOICE_FIELDS = Set.of("problem", "options", "citations");

    private static final Set<String> OPTION_FIELDS = Set.of("id", "text");

    private static final Set<String> REVISIT_FIELDS =
            Set.of("decision", "conclusion", "statement", "citations", "parts");

    private static final Set<String> PART_FIELDS = Set.of("text", "citation");

    private static final Pattern OPTION_ID = Pattern.compile("[a-z0-9-]{1,16}");

    /**
     * A claim that the decision's matter is settled, which only a fully evidenced revisit may make (V52). Every form of
     * the four verbs counts, also "the fix" and "still resolving": a refused revisit is silent and counted, a wrong
     * settled claim reaches the team.
     */
    private static final Pattern SETTLED = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:resolv(?:e|ed|es|ing)|solv(?:e|ed|es|ing)|fix(?:es|ed|ing)?|settl(?:e|ed|es|ing))(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+");

    private static final Pattern SPACES = Pattern.compile("\\s+");

    private TeamSealLoop() {}

    /**
     * @param candidate the prompted problem, whose practice and identity come from the sealed rows (V50a)
     * @param citations the results that the choice point cites, each once
     */
    public record ChoicePoint(TeamChoices.Candidate candidate, List<TeamPost.Option> options, List<UUID> citations) {
        public ChoicePoint {
            options = List.copyOf(options);
            citations = List.copyOf(citations);
        }
    }

    /** @param citations the new version's results that the conclusion rests on, each once */
    public record Revisit(
            TeamDecisionReads.Head decision, TeamPost.Conclusion conclusion, String statement, List<UUID> citations) {
        public Revisit {
            citations = List.copyOf(citations);
        }

        @Override
        public String toString() {
            return "TeamSealLoop.Revisit[decision=" + decision.id() + ", conclusion=" + conclusion + "]";
        }
    }

    /** A decision whose revisit was missing or did not pass. After the second call it stays silent (V53). */
    public record RevisitRefusal(UUID decisionId, Reason reason) {}

    /** The choice point, null for none, or the refusal of the whole reply. */
    sealed interface ChoiceRead {}

    record ChoiceOf(@Nullable ChoicePoint choice) implements ChoiceRead {}

    record ChoiceRefused(Reason reason) implements ChoiceRead {}

    static ChoiceRead choice(
            JsonNode node,
            List<TeamChoices.Candidate> candidates,
            TeamSealPacket packet,
            TeamSealReply.MemberNames names) {
        if (node.isNull()) return new ChoiceOf(null);
        if (!node.isObject() || !CHOICE_FIELDS.equals(Set.copyOf(node.propertyNames()))) {
            return new ChoiceRefused(Reason.MALFORMED);
        }
        var problem = TeamSealReply.id(node.get("problem"));
        if (problem == null) return new ChoiceRefused(Reason.MALFORMED);
        // The model names a candidate by its key only. Another team's problem, a person's or one with no choice is
        // not among them, so nothing it names can carry an identity the rows do not hold.
        var candidate = candidates.stream()
                .filter(each -> each.problemId().equals(problem))
                .findFirst()
                .orElse(null);
        if (candidate == null) return new ChoiceRefused(Reason.UNKNOWN_CITATION);
        var optionNodes = node.get("options");
        if (!optionNodes.isArray() || optionNodes.size() < 2 || optionNodes.size() > 3) {
            return new ChoiceRefused(Reason.MALFORMED);
        }
        var options = new ArrayList<TeamPost.Option>();
        var ids = new HashSet<String>();
        for (var option : optionNodes) {
            if (!option.isObject() || !OPTION_FIELDS.equals(Set.copyOf(option.propertyNames()))) {
                return new ChoiceRefused(Reason.MALFORMED);
            }
            var id = option.get("id");
            var text = option.get("text");
            if (!id.isString() || !OPTION_ID.matcher(id.asString()).matches() || !ids.add(id.asString())) {
                return new ChoiceRefused(Reason.MALFORMED);
            }
            if (!text.isString() || !TeamSealReply.storable(text.asString(), MAX_OPTION)) {
                return new ChoiceRefused(Reason.MALFORMED);
            }
            var refused = TeamSealReply.wording(text.asString(), names);
            if (refused != null) return new ChoiceRefused(refused);
            options.add(new TeamPost.Option(id.asString(), text.asString()));
        }
        var citations = TeamSealReply.ids(node.get("citations"));
        if (citations == null) return new ChoiceRefused(Reason.MALFORMED);
        if (citations.isEmpty()) return new ChoiceRefused(Reason.NO_CITATION);
        if (!packet.citable().containsAll(citations)) return new ChoiceRefused(Reason.UNKNOWN_CITATION);
        return new ChoiceOf(new ChoicePoint(candidate, options, List.copyOf(citations)));
    }

    /** The revisits that passed and the decisions whose revisit did not, or null when the reply is refused. */
    public record RevisitsRead(List<Revisit> revisits, List<RevisitRefusal> refused) {
        public RevisitsRead {
            revisits = List.copyOf(revisits);
            refused = List.copyOf(refused);
        }
    }

    sealed interface RevisitRead {}

    record RevisitsOf(RevisitsRead read) implements RevisitRead {}

    record RevisitsRefused(Reason reason) implements RevisitRead {}

    /**
     * Each decision recorded on an earlier version is due one revisit. A revisit of anything else refuses the whole
     * reply, as a citation of a decision that is not current does (V25). A due revisit that is missing or fails its
     * own rules is refused alone, so the post can still go without it.
     */
    static RevisitRead revisits(JsonNode node, TeamSealPacket packet, TeamSealReply.MemberNames names) {
        if (!node.isArray()) return new RevisitsRefused(Reason.MALFORMED);
        Set<UUID> current = new HashSet<>();
        Map<Long, Boolean> metPractices = new HashMap<>();
        Map<UUID, ResultOutcome> outcomes = new HashMap<>();
        UUID version = null;
        for (var read : packet.results()) {
            if (read.earlier()) continue;
            var result = read.row().result();
            current.add(result.id());
            outcomes.put(result.id(), result.candidate().outcome());
            metPractices.merge(
                    result.candidate().practiceId(),
                    result.candidate().outcome() == ResultOutcome.MET,
                    Boolean::logicalOr);
            version = read.row().versionId();
        }
        var due = new LinkedHashMap<UUID, TeamDecisionReads.Head>();
        // A decision on a version that ended is not revisited: what it rested on is gone (TEAM-PROOF A4).
        for (var decision : packet.usable()) {
            if (!decision.versionId().equals(version)) due.put(decision.id(), decision);
        }
        var refused = new ArrayList<RevisitRefusal>();
        // A due decision that the budget dropped was never read, so no reply can revisit it.
        for (var decision : packet.unread()) {
            if (!decision.versionId().equals(version)) {
                refused.add(new RevisitRefusal(decision.id(), Reason.LEFT_OUT));
            }
        }
        var seen = new HashSet<UUID>();
        var revisits = new ArrayList<Revisit>();
        for (var entry : node) {
            if (!entry.isObject()) return new RevisitsRefused(Reason.MALFORMED);
            var decisionId = TeamSealReply.id(entry.get("decision"));
            if (decisionId == null) return new RevisitsRefused(Reason.MALFORMED);
            var decision = due.get(decisionId);
            if (decision == null) return new RevisitsRefused(Reason.UNKNOWN_CITATION);
            if (!seen.add(decisionId)) return new RevisitsRefused(Reason.MALFORMED);
            var citations = TeamSealReply.ids(entry.path("citations"));
            var reason = citations == null
                    ? Reason.MALFORMED
                    : check(entry, citations, decision, current, outcomes, metPractices, names);
            if (reason != null || citations == null) {
                refused.add(new RevisitRefusal(decisionId, reason == null ? Reason.MALFORMED : reason));
            } else {
                revisits.add(new Revisit(
                        decision,
                        TeamPost.Conclusion.valueOf(entry.get("conclusion").asString()),
                        entry.get("statement").asString(),
                        List.copyOf(citations)));
            }
        }
        for (var decisionId : due.keySet()) {
            if (!seen.contains(decisionId)) refused.add(new RevisitRefusal(decisionId, Reason.MISSING));
        }
        return new RevisitsOf(new RevisitsRead(revisits, refused));
    }

    /** Why one revisit does not pass, or null when it does. */
    private static @Nullable Reason check(
            JsonNode entry,
            Set<UUID> citations,
            TeamDecisionReads.Head decision,
            Set<UUID> current,
            Map<UUID, ResultOutcome> outcomes,
            Map<Long, Boolean> metPractices,
            TeamSealReply.MemberNames names) {
        if (!REVISIT_FIELDS.equals(Set.copyOf(entry.propertyNames()))) return Reason.MALFORMED;
        var conclusionName = entry.get("conclusion").asString("");
        var conclusion = Arrays.stream(TeamPost.Conclusion.values())
                .filter(each -> each.name().equals(conclusionName))
                .findFirst()
                .orElse(null);
        var statement = entry.get("statement");
        var parts = entry.get("parts");
        if (conclusion == null
                || !statement.isString()
                || !TeamSealReply.storable(statement.asString(), MAX_STATEMENT)
                || !parts.isArray()) {
            return Reason.MALFORMED;
        }
        var wording = TeamSealReply.wording(statement.asString(), names);
        if (wording != null) return wording;
        // A revisit reads the new version: an earlier observation is what the decision already knew.
        if (citations.isEmpty()) return Reason.NO_CITATION;
        if (!current.containsAll(citations)) return Reason.UNKNOWN_CITATION;
        if (conclusion != TeamPost.Conclusion.FULLY_EVIDENCED) {
            if (!parts.isEmpty()) return Reason.MALFORMED;
            return SETTLED.matcher(statement.asString()).find() ? Reason.UNEARNED_CONCLUSION : null;
        }
        return fullyEvidenced(parts, decision, outcomes, metPractices) ? null : Reason.UNEARNED_CONCLUSION;
    }

    /**
     * Evidence for every part of the note (TEAM-MENTOR § 11 rule 3): each part quotes one whole sentence of the note
     * and cites a met result of the new version, every sentence of the note is quoted, and the decision's own practice
     * is met on the new version. A fragment would let one short phrase that recurs in each sentence stand for the whole
     * note. A note with no sentence has nothing to evidence.
     */
    private static boolean fullyEvidenced(
            JsonNode parts,
            TeamDecisionReads.Head decision,
            Map<UUID, ResultOutcome> outcomes,
            Map<Long, Boolean> metPractices) {
        var note = decision.note();
        if (note == null || note.isBlank() || parts.isEmpty()) return false;
        if (!metPractices.getOrDefault(decision.practiceId(), false)) return false;
        var sentences = SENTENCE_END
                .splitAsStream(note.strip())
                .map(TeamSealLoop::normalized)
                .filter(sentence -> !sentence.isEmpty())
                .collect(Collectors.toSet());
        var quoted = new HashSet<String>();
        for (var part : parts) {
            if (!part.isObject() || !PART_FIELDS.equals(Set.copyOf(part.propertyNames()))) return false;
            var text = part.get("text");
            var citation = TeamSealReply.id(part.get("citation"));
            if (!text.isString() || !sentences.contains(normalized(text.asString()))) return false;
            if (citation == null || outcomes.get(citation) != ResultOutcome.MET) return false;
            quoted.add(normalized(text.asString()));
        }
        return quoted.equals(sentences);
    }

    /** The sentence with its outer space dropped and each run of space read as one, so a line break still quotes. */
    private static String normalized(String sentence) {
        return SPACES.matcher(sentence.strip()).replaceAll(" ");
    }
}
