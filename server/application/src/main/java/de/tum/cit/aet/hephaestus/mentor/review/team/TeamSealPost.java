package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The seal post that a checked reply becomes (RV3 § 5.2). It rests on every row that the call read, cited or not, at
 * the packet's ordinals, so a redaction of any of them redacts the post. It cites only the results that the reply cites,
 * and the choice point and each revisit name theirs by those ordinals.
 */
public final class TeamSealPost {
    private TeamSealPost() {}

    /**
     * @param requestId the mentor request that the post answers
     * @throws IllegalArgumentException when the reply cites a result that the packet did not read
     */
    public static TeamPost of(
            ReviewScope.Team team, UUID reviewId, UUID requestId, TeamSealPacket packet, TeamSealReply.Accepted reply) {
        var choice = reply.choice();
        var cited = new HashSet<>(reply.citations());
        if (choice != null) cited.addAll(choice.citations());
        reply.revisits().forEach(revisit -> cited.addAll(revisit.citations()));
        if (!packet.citable().containsAll(cited)) {
            throw new IllegalArgumentException("A post cites only results that its packet read");
        }
        Map<UUID, Integer> ordinals = new HashMap<>();
        List<TeamPost.Source> sources = new ArrayList<>();
        for (var source : packet.sources()) {
            boolean result = source.kind() == BasisKind.RESULT;
            if (result) ordinals.put(source.id(), source.ordinal());
            sources.add(new TeamPost.Source(
                    source.ordinal(),
                    TeamMessageSourceKind.valueOf(source.kind().name()),
                    source.id(),
                    source.revision(),
                    source.at(),
                    result && cited.contains(source.id()),
                    null));
        }
        var offered = choice == null
                ? null
                : new TeamPost.Choice(
                        choice.candidate().problemId(),
                        choice.candidate().practiceId(),
                        choice.candidate().problemIdentity(),
                        choice.options(),
                        ordinalsOf(choice.citations(), ordinals));
        var revisits = reply.revisits().stream()
                .map(revisit -> new TeamPost.Revisit(
                        revisit.decision().rootId(),
                        revisit.decision().id(),
                        revisit.conclusion(),
                        revisit.statement(),
                        ordinalsOf(revisit.citations(), ordinals)))
                .toList();
        return new TeamPost(
                team.workspaceId(),
                team.teamId(),
                reviewId,
                requestId,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed(reply.body(), offered, revisits),
                sources);
    }

    private static List<Integer> ordinalsOf(List<UUID> results, Map<UUID, Integer> ordinals) {
        return results.stream().map(ordinals::get).map(Objects::requireNonNull).toList();
    }
}
