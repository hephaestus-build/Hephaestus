package de.tum.cit.aet.hephaestus.mentor.review.team;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewReads.Place;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * The seal post that a checked reply becomes (RV3 § 5.2). It rests on every row that the call read, cited or not, in
 * the packet's order, so a redaction of any of them redacts the post. It cites only the results that the reply cites.
 * A cited result is one source for each place in the work that it points at, so the discussion can open each of them,
 * and the choice point and each revisit name all of them by their ordinals.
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
        Map<UUID, List<Place>> places = packet.results().stream()
                .collect(Collectors.toMap(
                        TeamSealPacket.ReadResult::id, read -> read.row().places()));
        Map<UUID, List<Integer>> ordinals = new HashMap<>();
        List<TeamPost.Source> sources = new ArrayList<>();
        for (var source : packet.sources()) {
            boolean quoted = source.kind() == BasisKind.RESULT && cited.contains(source.id());
            int first = sources.size();
            if (quoted) {
                for (var place : places.getOrDefault(source.id(), List.of())) {
                    var anchor = new TeamPost.Anchor(place.snapshotId(), place.elementId());
                    sources.add(source(sources.size(), source, true, anchor));
                }
            }
            // A result that points at no element, and every row that the post does not cite, is one source.
            if (sources.size() == first) sources.add(source(first, source, quoted, null));
            if (quoted) {
                ordinals.put(
                        source.id(),
                        IntStream.range(first, sources.size()).boxed().toList());
            }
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

    private static List<Integer> ordinalsOf(List<UUID> results, Map<UUID, List<Integer>> ordinals) {
        return results.stream()
                .flatMap(result -> Objects.requireNonNull(ordinals.get(result)).stream())
                .toList();
    }
}
