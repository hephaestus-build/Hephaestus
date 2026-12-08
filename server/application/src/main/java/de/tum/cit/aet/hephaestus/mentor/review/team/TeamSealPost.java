package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * The seal post that a checked reply becomes (RV3 § 5.2). It rests on every row that the call read, cited or not, at
 * the packet's ordinals, so a redaction of any of them redacts the post. It cites only the results that the reply cites.
 */
public final class TeamSealPost {
    private TeamSealPost() {}

    /**
     * @param requestId the mentor request that the post answers
     * @throws IllegalArgumentException when the reply cites a result that the packet did not read
     */
    public static TeamPost of(
            ReviewScope.Team team, UUID reviewId, UUID requestId, TeamSealPacket packet, TeamSealReply.Accepted reply) {
        var cited = new HashSet<>(reply.citations());
        if (!packet.citable().containsAll(cited)) {
            throw new IllegalArgumentException("A post cites only results that its packet read");
        }
        List<TeamPost.Source> sources = packet.sources().stream()
                .map(source -> new TeamPost.Source(
                        source.ordinal(),
                        TeamMessageSourceKind.valueOf(source.kind().name()),
                        source.id(),
                        source.revision(),
                        source.at(),
                        source.kind() == BasisKind.RESULT && cited.contains(source.id()),
                        null))
                .toList();
        return new TeamPost(
                team.workspaceId(),
                team.teamId(),
                reviewId,
                requestId,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed(reply.body(), null, List.of()),
                sources);
    }
}
