package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Account identity translation stays on the connected SCM instance. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ScmConversationWorkQuery implements ConversationWorkQuery {
    private final GitProviderRegistry providers;
    private final RepositorySources repositorySources;
    private final ConversationContextQueryRepository queries;
    private final RepositoryReadAccess access;

    /**
     * The workspace's connected instance and the account's provider actors on it.
     *
     * @param userIds the account's actors on the instance; empty when it has no active link there
     * @param confirmed the repositories that the account is confirmed to read; none without an actor
     */
    public record Actors(long providerId, @Nullable IntegrationKind kind, List<Long> userIds, Set<Long> confirmed) {
        public Actors {
            userIds = List.copyOf(userIds);
            confirmed = Set.copyOf(confirmed);
        }
    }

    /** The account's actors on the connected instance; empty when the workspace connects no instance. */
    public Optional<Actors> actors(long workspaceId, long accountId) {
        return linked(workspaceId, accountId)
                .map(found -> found.userIds().isEmpty()
                        ? found
                        : new Actors(
                                found.providerId(),
                                found.kind(),
                                found.userIds(),
                                access.confirmedFor(workspaceId, accountId)));
    }

    private Optional<Actors> linked(long workspaceId, long accountId) {
        return repositorySources.providerId(workspaceId).map(connected -> {
            var linked = providers.accountActors(accountId).stream()
                    .filter(actor -> actor.providerId() == connected)
                    .toList();
            return new Actors(
                    connected,
                    linked.isEmpty()
                            ? null
                            : IntegrationKind.fromName(linked.getFirst().providerType()),
                    linked.stream()
                            .map(GitProviderRegistry.ActorProfile::actorId)
                            .distinct()
                            .toList(),
                    Set.of());
        });
    }

    @Override
    public Reach reach(Long workspaceId, Long accountId) {
        return reachOf(linked(workspaceId, accountId));
    }

    /** What {@link #actors} found, as a reach: no connected instance, no linked actor on it, or readable work. */
    public static Reach reachOf(Optional<Actors> actors) {
        return actors.map(found -> found.userIds().isEmpty() ? Reach.NOT_LINKED : Reach.READABLE)
                .orElse(Reach.NO_INSTANCE);
    }

    @Override
    public Optional<ConversationUserCounts> fetchUserCounts(
            Long workspaceId, Long accountId, Instant twoWeeksAgo, Instant weekAgo, Instant now) {
        return actors(workspaceId, accountId)
                .filter(actors -> !actors.userIds().isEmpty())
                .map(actors -> queries.fetchUserCounts(
                        workspaceId,
                        actors.providerId(),
                        IntegrationKind.GITLAB.equals(Objects.requireNonNull(actors.kind())),
                        actors.userIds(),
                        actors.confirmed(),
                        new ConversationContextQueryRepository.Weeks(twoWeeksAgo, weekAgo, now)));
    }

    @Override
    public List<AssignedIssue> findAssignedOpenIssues(Long workspaceId, Long accountId) {
        return actors(workspaceId, accountId)
                .filter(actors -> !actors.userIds().isEmpty())
                .map(
                        actors -> queries
                                .findAssignedOpenIssues(
                                        workspaceId, actors.providerId(), actors.userIds(), actors.confirmed())
                                .stream()
                                .map(ScmConversationWorkQuery::assigned)
                                .toList())
                .orElse(List.of());
    }

    @Override
    public List<RequestedReview> findPendingReviewRequestPrs(Long workspaceId, Long accountId) {
        return actors(workspaceId, accountId)
                .filter(actors -> !actors.userIds().isEmpty())
                .map(actors -> queries.findPendingReviewRequestPrs(
                        workspaceId,
                        actors.providerId(),
                        IntegrationKind.GITLAB.equals(Objects.requireNonNull(actors.kind())),
                        actors.userIds(),
                        actors.confirmed()))
                .orElse(List.of());
    }

    private static AssignedIssue assigned(Issue issue) {
        Repository repository = issue.getRepository();
        Milestone milestone = issue.getMilestone();
        return new AssignedIssue(
                issue.getId(),
                issue.getNumber(),
                issue.getTitle(),
                issue.getHtmlUrl(),
                repository == null ? null : repository.getNameWithOwner(),
                milestone == null ? null : milestone.getTitle(),
                milestone == null ? null : milestone.getDueOn(),
                issue.getCreatedAt(),
                issue.getUpdatedAt(),
                issue.getLabels().stream().map(Label::getName).sorted().toList());
    }
}
