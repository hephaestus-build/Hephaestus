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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Account identity translation stays on the connected SCM instance. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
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

    /** One query per provider. Two imports of the same mirror must not count the work twice. */
    public List<Actors> actors(long workspaceId, long accountId) {
        return linked(workspaceId, accountId, true);
    }

    private List<Actors> linked(long workspaceId, long accountId, boolean withAccess) {
        var imports = repositorySources.providerIds(workspaceId);
        if (imports.isEmpty()) return List.of();
        var byProvider = providers.accountActors(accountId).stream()
                .filter(actor -> imports.containsValue(actor.providerId()))
                .collect(Collectors.groupingBy(GitProviderRegistry.ActorProfile::providerId));
        Map<Long, Set<Long>> allowed =
                !withAccess || byProvider.isEmpty() ? Map.of() : access.confirmedByConnection(workspaceId, accountId);
        return imports.values().stream()
                .distinct()
                .sorted()
                .map(provider -> {
                    var linked = byProvider.getOrDefault(provider, List.of());
                    var kinds = linked.stream()
                            .map(GitProviderRegistry.ActorProfile::providerType)
                            .distinct()
                            .toList();
                    if (kinds.size() != 1) return new Actors(provider, null, List.of(), Set.of());
                    var confirmed = imports.entrySet().stream()
                            .filter(entry -> entry.getValue().equals(provider))
                            .flatMap(entry -> allowed.getOrDefault(entry.getKey(), Set.of()).stream())
                            .collect(Collectors.toSet());
                    return new Actors(
                            provider,
                            IntegrationKind.fromName(kinds.getFirst()),
                            linked.stream()
                                    .map(GitProviderRegistry.ActorProfile::actorId)
                                    .distinct()
                                    .toList(),
                            confirmed);
                })
                .toList();
    }

    @Override
    public Reach reach(Long workspaceId, Long accountId) {
        return reachOf(linked(workspaceId, accountId, false));
    }

    static Reach reachOf(List<Actors> actors) {
        if (actors.isEmpty()) return Reach.NO_INSTANCE;
        return actors.stream().anyMatch(found -> !found.userIds().isEmpty()) ? Reach.READABLE : Reach.NOT_LINKED;
    }

    /** Apply one limit after merging each provider's newest rows. */
    public static <T> List<T> recent(
            List<Actors> actors, int limit, Function<Actors, List<T>> load, Function<T, @Nullable Instant> time) {
        return actors.stream()
                .filter(scope -> !scope.userIds().isEmpty())
                .flatMap(scope -> load.apply(scope).stream())
                .sorted(Comparator.comparing(time, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(limit)
                .toList();
    }

    public static @Nullable Instant lastUpdated(Issue issue) {
        return issue.getUpdatedAt() == null ? issue.getCreatedAt() : issue.getUpdatedAt();
    }

    @Override
    public Optional<ConversationUserCounts> fetchUserCounts(
            Long workspaceId, Long accountId, Instant twoWeeksAgo, Instant weekAgo, Instant now) {
        var weeks = new ConversationContextQueryRepository.Weeks(twoWeeksAgo, weekAgo, now);
        return actors(workspaceId, accountId).stream()
                .filter(scope -> !scope.userIds().isEmpty())
                .map(scope -> queries.fetchUserCounts(
                        workspaceId,
                        scope.providerId(),
                        IntegrationKind.GITLAB.equals(scope.kind()),
                        scope.userIds(),
                        scope.confirmed(),
                        weeks))
                .reduce((a, b) -> new ConversationUserCounts(
                        a.openPRs() + b.openPRs(),
                        a.mergedThisWeek() + b.mergedThisWeek(),
                        a.mergedLastWeek() + b.mergedLastWeek(),
                        a.openIssues() + b.openIssues(),
                        a.reviewsGivenThisWeek() + b.reviewsGivenThisWeek(),
                        a.reviewsGivenLastWeek() + b.reviewsGivenLastWeek(),
                        a.reviewsReceivedThisWeek() + b.reviewsReceivedThisWeek(),
                        a.pendingReviewRequests() + b.pendingReviewRequests(),
                        a.unresolvedThreads() + b.unresolvedThreads()));
    }

    private List<Actors> readable(long workspaceId, long accountId) {
        var scopes = actors(workspaceId, accountId);
        if (reachOf(scopes) != Reach.READABLE) throw new NoSuchElementException();
        return scopes;
    }

    @Override
    public List<AssignedIssue> findAssignedOpenIssues(Long workspaceId, Long accountId) {
        return recent(
                        readable(workspaceId, accountId),
                        Integer.MAX_VALUE,
                        scope -> queries.findAssignedOpenIssues(
                                workspaceId, scope.providerId(), scope.userIds(), scope.confirmed()),
                        Issue::getCreatedAt)
                .stream()
                .map(ScmConversationWorkQuery::assigned)
                .toList();
    }

    @Override
    public List<RequestedReview> findPendingReviewRequestPrs(Long workspaceId, Long accountId) {
        return recent(
                readable(workspaceId, accountId),
                Integer.MAX_VALUE,
                scope -> queries.findPendingReviewRequestPrs(
                        workspaceId,
                        scope.providerId(),
                        IntegrationKind.GITLAB.equals(scope.kind()),
                        scope.userIds(),
                        scope.confirmed()),
                RequestedReview::createdAt);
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
