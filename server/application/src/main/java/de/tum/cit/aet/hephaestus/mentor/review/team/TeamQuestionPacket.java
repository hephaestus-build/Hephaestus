package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket.Item;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket.Role;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket.Section;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestions;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceRef;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceScope;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

/**
 * What the call that answers a member's question reads (RV3b4, what the turn reads): the review's packet as the seal
 * post reads it, the question, pinned, and the messages before it in the same thread, newest first, so the budget drops
 * the oldest first. Each is a source of the answer, so a redaction of any of them redacts the answer. The question and
 * each message name no author: the question is "a member's question". The answer always reads the asked review, so it
 * always rests on the submitted version that the review read, also when it reads none of the review's results: the
 * version's end then redacts it.
 *
 * @param results the results that the answer may cite
 * @param questionId the message that the answer answers
 */
public record TeamQuestionPacket(
        List<Item> items,
        List<TeamSealPacket.Source> sources,
        List<TeamSealPacket.ReadResult> results,
        UUID questionId) {

    /** The most messages before the question that the call reads. */
    public static final int EARLIER = 10;

    public TeamQuestionPacket {
        items = List.copyOf(items);
        sources = List.copyOf(sources);
        results = List.copyOf(results);
    }

    /** What the budget made of the packet. */
    public sealed interface Fit permits Fitted, TooLarge {}

    /** The packet as far as the call reads it, and the assembled payload. */
    public record Fitted(TeamQuestionPacket packet, ContextPacket.Ready ready) implements Fit {}

    /** The question and the review's cause do not fit together. */
    public record TooLarge() implements Fit {}

    /** The results that the answer may cite, by id. */
    public Set<UUID> citable() {
        return results.stream().map(TeamSealPacket.ReadResult::id).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Assembles the packet within its budget.
     *
     * @param versionId the submitted version that the asked review read
     * @param earlier the messages before the question, newest first
     */
    public static Fit fit(
            ObjectMapper mapper,
            TeamSealPacket.Input review,
            UUID versionId,
            TeamQuestions.Question question,
            List<TeamQuestions.Earlier> earlier) {
        var packet = of(mapper, review, versionId, question, earlier);
        return switch (ContextPacket.assemble(
                mapper, packet.items(), ContextPacket.MAX_TOKENS, ContextPacket::estimatedTokens)) {
            case ContextPacket.Ready ready -> new Fitted(packet.read(ready), ready);
            case ContextPacket.TooLarge _ -> new TooLarge();
        };
    }

    static TeamQuestionPacket of(
            ObjectMapper mapper,
            TeamSealPacket.Input input,
            UUID versionId,
            TeamQuestions.Question question,
            List<TeamQuestions.Earlier> earlier) {
        var review = TeamSealPacket.of(mapper, input);
        var scope = new SourceScope.Team(input.workspaceId(), input.teamId());
        var items = new ArrayList<>(review.items());
        var sources = new ArrayList<TeamSealPacket.Source>();
        // The review's cause is pinned, so its version is read with it: the store requires the version of every review
        // that a post rests on, beside it.
        boolean version = false;
        for (var read : review.sources()) {
            if (read.kind() != BasisKind.VERSION || !read.id().equals(versionId)) {
                sources.add(read);
                continue;
            }
            var with = new HashSet<>(read.readWith());
            with.add(input.reviewId());
            sources.add(new TeamSealPacket.Source(read.ordinal(), read.kind(), read.id(), read.at(), with));
            version = true;
        }
        if (!version) {
            sources.add(new TeamSealPacket.Source(
                    sources.size(), BasisKind.VERSION, versionId, input.sealedAt(), Set.of(input.reviewId())));
        }
        var asked = mapper.createObjectNode().put("from", "a member").put("question", question.text());
        items.add(
                item(Section.INPUT, Role.PERSON, true, question.messageId(), scope, mapper.writeValueAsString(asked)));
        sources.add(new TeamSealPacket.Source(
                sources.size(),
                BasisKind.MESSAGE,
                question.messageId(),
                question.askedAt(),
                Set.of(question.messageId())));
        for (var message : earlier.stream().limit(EARLIER).toList()) {
            var text = mapper.createObjectNode()
                    .put("from", message.byMember() ? "a member" : "Hephaestus")
                    .put("message", message.text());
            items.add(item(
                    Section.PLACE,
                    message.byMember() ? Role.PERSON : Role.MENTOR,
                    false,
                    message.messageId(),
                    scope,
                    mapper.writeValueAsString(text)));
            sources.add(new TeamSealPacket.Source(
                    sources.size(),
                    BasisKind.MESSAGE,
                    message.messageId(),
                    message.writtenAt(),
                    Set.of(message.messageId())));
        }
        return new TeamQuestionPacket(items, sources, review.results(), question.messageId());
    }

    /**
     * The packet as far as the call read it: an item that the budget dropped is not read, and neither is a row that only
     * such items read. The basis and the answer rest on this.
     */
    TeamQuestionPacket read(ContextPacket.Ready ready) {
        Set<UUID> kept =
                ready.refs().stream().map(ref -> UUID.fromString(ref.id())).collect(Collectors.toSet());
        return new TeamQuestionPacket(
                items.stream()
                        .filter(item -> kept.contains(UUID.fromString(item.ref().id())))
                        .toList(),
                sources.stream()
                        .filter(source -> !Collections.disjoint(source.readWith(), kept))
                        .toList(),
                results.stream().filter(result -> kept.contains(result.id())).toList(),
                questionId);
    }

    private static Item item(Section section, Role role, boolean pinned, UUID id, SourceScope scope, String text) {
        var ref = new SourceRef(
                BasisKind.MESSAGE.name().toLowerCase(Locale.ROOT), id.toString(), TeamSealPacket.REVISION, scope);
        return new Item(section, role, ref, pinned, text);
    }

    @Override
    public String toString() {
        return "TeamQuestionPacket[items=" + items.size() + ", sources=" + sources.size() + ", results="
                + results.size() + "]";
    }
}
