package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DateTimeUtils.toInstant;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHBot;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHClosedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHReviewRequestedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHTeam;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHUser;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Who closed work and who asked for a review, as GitHub's timeline or a webhook says it. Oldest first. */
public record GitHubTimeline(List<Act> acts) {
    public sealed interface Act {
        @Nullable
        GitHubUserDTO by();

        Instant at();
    }

    public record Closed(@Nullable GitHubUserDTO by, Instant at) implements Act {}

    /** Exactly one of {@code person} and {@code teamId} is set. */
    public record Requested(
            @Nullable GitHubUserDTO person,
            @Nullable Long teamId,
            @Nullable GitHubUserDTO by,
            Instant at) implements Act {}

    /** As {@link Requested}, for a request that {@code by} took back. Only a webhook says it. */
    public record RequestRemoved(
            @Nullable GitHubUserDTO person,
            @Nullable Long teamId,
            @Nullable GitHubUserDTO by,
            Instant at) implements Act {}

    public static GitHubTimeline of(@Nullable Act act) {
        return new GitHubTimeline(act == null ? List.of() : List.of(act));
    }

    public static GitHubTimeline of(@Nullable GHIssue issue) {
        var items = issue == null ? null : issue.getTimelineItems();
        return of(items == null ? null : items.getNodes());
    }

    public static GitHubTimeline of(@Nullable GHPullRequest pull) {
        var items = pull == null ? null : pull.getTimelineItems();
        return of(items == null ? null : items.getNodes());
    }

    private static GitHubTimeline of(@Nullable List<?> nodes) {
        return new GitHubTimeline(
                nodes == null
                        ? List.of()
                        : nodes.stream()
                                .map(GitHubTimeline::act)
                                .filter(Objects::nonNull)
                                .toList());
    }

    private static @Nullable Act act(@Nullable Object node) {
        return switch (node) {
            case GHClosedEvent closed ->
                new Closed(
                        GitHubUserDTO.fromActor(closed.getActor()),
                        Objects.requireNonNull(toInstant(closed.getCreatedAt())));
            case GHReviewRequestedEvent asked -> requested(asked);
            case null, default -> null;
        };
    }

    private static @Nullable Act requested(GHReviewRequestedEvent asked) {
        GitHubUserDTO by = GitHubUserDTO.fromActor(asked.getActor());
        Instant at = Objects.requireNonNull(toInstant(asked.getCreatedAt()));
        return switch (asked.getRequestedReviewer()) {
            case GHUser user -> new Requested(GitHubUserDTO.fromUser(user), null, by, at);
            case GHBot bot -> new Requested(GitHubUserDTO.fromBot(bot), null, by, at);
            case GHTeam team
            when team.getDatabaseId() != null ->
                new Requested(null, team.getDatabaseId().longValue(), by, at);
            case null, default -> null;
        };
    }
}
