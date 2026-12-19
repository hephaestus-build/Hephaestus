package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.MemberNames;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealReply.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewReads.Place;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The check of what the model wrote to answer a member's question (RV3b4, what it may answer), and the post that a
 * checked reply becomes. The model's output is untrusted, and so are the question and the thread that it read: an
 * instruction in them changes no rule, because every check runs on the reply.
 *
 * <p>A reply passes only with the exact shape. An answer about the work cites at least one result of the packet. A
 * reply that says the evidence does not settle the question ({@code cannotSay}) cites none: it rests on the question
 * alone. The body names no member, grades nothing and does not claim that the team agreed or that a matter is settled,
 * because every current member reads it.
 */
public final class TeamQuestionReply {
    /** At most this many code points of body. */
    static final int MAX_BODY = 2_000;

    private static final Set<String> FIELDS = Set.of("body", "citations", "cannotSay");

    /**
     * A claim that the team agreed, or that a matter is settled. Only the team says so, in its own decisions: the
     * answer reads the evidence, not the team's mind.
     */
    private static final Pattern CONCLUDED = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:(?:the\\s+)?team\\s+(?:has\\s+|have\\s+)?(?:agreed|decided)|you\\s+(?:all\\s+)?"
                    + "(?:agreed|decided)|consensus|(?:is|are|was|were|has\\s+been|have\\s+been)\\s+(?:settled|"
                    + "resolved))(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private TeamQuestionReply() {}

    public sealed interface Checked permits Accepted, Refused {}

    /**
     * @param citations the cited results, each once, in the order the model gave; none when {@code cannotSay}
     * @param cannotSay whether the reply says that the evidence does not settle the question
     */
    public record Accepted(String body, List<UUID> citations, boolean cannotSay) implements Checked {
        public Accepted {
            citations = List.copyOf(citations);
        }

        @Override
        public String toString() {
            return "TeamQuestionReply.Accepted[citations=" + citations.size() + ", cannotSay=" + cannotSay + "]";
        }
    }

    public record Refused(Reason reason) implements Checked {}

    public static Checked check(ObjectMapper mapper, String output, TeamQuestionPacket packet, MemberNames names) {
        JsonNode reply;
        try {
            reply = mapper.readTree(output);
        } catch (JacksonException notJson) {
            return new Refused(Reason.MALFORMED);
        }
        if (!reply.isObject() || !FIELDS.equals(new HashSet<>(reply.propertyNames())))
            return new Refused(Reason.MALFORMED);
        var bodyNode = reply.get("body");
        var cannotSayNode = reply.get("cannotSay");
        if (!bodyNode.isString() || !cannotSayNode.isBoolean()) return new Refused(Reason.MALFORMED);
        String body = bodyNode.asString();
        boolean cannotSay = cannotSayNode.asBoolean();
        if (!TeamSealReply.storable(body, MAX_BODY)) return new Refused(Reason.MALFORMED);
        var cited = TeamSealReply.ids(reply.get("citations"));
        if (cited == null) return new Refused(Reason.MALFORMED);
        // A reply that cannot say rests on the question alone, so it may not lean on a result it then quotes.
        if (cannotSay && !cited.isEmpty()) return new Refused(Reason.MALFORMED);
        if (!cannotSay && cited.isEmpty()) return new Refused(Reason.NO_CITATION);
        if (!packet.citable().containsAll(cited)) return new Refused(Reason.UNKNOWN_CITATION);
        var wording = TeamSealReply.wording(body, names);
        if (wording != null) return new Refused(wording);
        if (CONCLUDED.matcher(body).find()) return new Refused(Reason.UNEARNED_CONCLUSION);
        return new Accepted(body, new ArrayList<>(cited), cannotSay);
    }

    /**
     * The answer that a checked reply becomes. It rests on every row that the call read, cited or not, in the packet's
     * order, so a redaction of any of them redacts the answer. It cites the question and the results that the reply
     * cites; a cited result is one source for each place in the work that it points at.
     *
     * @param requestId the mentor request that the answer answers
     * @throws IllegalArgumentException when the reply cites a result that the packet did not read
     */
    public static TeamPost post(
            ReviewScope.Team team, UUID reviewId, UUID requestId, TeamQuestionPacket packet, Accepted reply) {
        var cited = new HashSet<>(reply.citations());
        if (!packet.citable().containsAll(cited)) {
            throw new IllegalArgumentException("An answer cites only results that its packet read");
        }
        Map<UUID, List<Place>> places = packet.results().stream()
                .collect(Collectors.toMap(
                        TeamSealPacket.ReadResult::id, read -> read.row().places()));
        List<TeamPost.Source> sources = new ArrayList<>();
        for (var source : packet.sources()) {
            boolean quoted = source.kind() == BasisKind.RESULT && cited.contains(source.id());
            boolean question = source.kind() == BasisKind.MESSAGE && source.id().equals(packet.questionId());
            int first = sources.size();
            if (quoted) {
                for (var place : places.getOrDefault(source.id(), List.of())) {
                    var anchor = new TeamPost.Anchor(place.snapshotId(), place.elementId());
                    sources.add(source(sources.size(), source, true, anchor));
                }
            }
            if (sources.size() == first) sources.add(source(first, source, quoted || question, null));
        }
        return new TeamPost(
                team.workspaceId(),
                team.teamId(),
                reviewId,
                requestId,
                TeamMessageKind.ANSWER,
                new TeamPost.Composed(reply.body(), null, List.of()),
                sources);
    }

    private static TeamPost.Source source(
            int ordinal, TeamSealPacket.Source read, boolean cited, TeamPost.@Nullable Anchor anchor) {
        return new TeamPost.Source(
                ordinal,
                TeamMessageSourceKind.valueOf(read.kind().name()),
                read.id(),
                read.revision(),
                read.at(),
                cited,
                anchor);
    }
}
