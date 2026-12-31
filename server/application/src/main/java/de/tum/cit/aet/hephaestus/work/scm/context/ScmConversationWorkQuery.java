package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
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
    private final OwnWork own;
    private final RepositoryReadAccess access;

    /** One query per provider. Two imports of the same mirror must not count the work twice. */
    public List<Reader> actors(long workspaceId, long accountId) {
        return linked(workspaceId, accountId, true);
    }

    private List<Reader> linked(long workspaceId, long accountId, boolean withAccess) {
        var imports = repositorySources.providerIds(workspaceId);
        if (imports.isEmpty()) return List.of();
        var byProvider = providers.accountActors(accountId).stream()
                .filter(actor -> imports.containsValue(actor.providerId()))
                .collect(Collectors.groupingBy(GitProviderRegistry.ActorProfile::providerId));
        Map<Source, Set<Feature>> allowed =
                !withAccess || byProvider.isEmpty() ? Map.of() : access.features(workspaceId, accountId);
        return imports.values().stream()
                .distinct()
                .sorted()
                .map(provider -> {
                    var linked = byProvider.getOrDefault(provider, List.of());
                    var kinds = linked.stream()
                            .map(GitProviderRegistry.ActorProfile::providerType)
                            .distinct()
                            .toList();
                    if (kinds.size() != 1) return new Reader(provider, null, List.of(), Map.of());
                    var confirmed = allowed.entrySet().stream()
                            .filter(entry ->
                                    provider.equals(imports.get(entry.getKey().connectionId())))
                            .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
                    return new Reader(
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

    static Reach reachOf(List<Reader> actors) {
        if (actors.isEmpty()) return Reach.NO_INSTANCE;
        return actors.stream().anyMatch(found -> !found.userIds().isEmpty()) ? Reach.READABLE : Reach.NOT_LINKED;
    }

    @Override
    public Optional<ConversationUserCounts> fetchUserCounts(
            Long workspaceId, Long accountId, Instant twoWeeksAgo, Instant weekAgo, Instant now) {
        return actors(workspaceId, accountId).stream()
                .filter(scope -> !scope.userIds().isEmpty())
                .map(scope -> own.of(scope).counts(workspaceId, scope, twoWeeksAgo, weekAgo, now))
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

    private List<Reader> readable(long workspaceId, long accountId) {
        var scopes = actors(workspaceId, accountId);
        if (reachOf(scopes) != Reach.READABLE) throw new NoSuchElementException();
        return scopes;
    }

    @Override
    public List<AssignedIssue> findAssignedOpenIssues(Long workspaceId, Long accountId) {
        return own.recent(
                readable(workspaceId, accountId),
                Integer.MAX_VALUE,
                (tool, reader) -> tool.assignedOpenIssues(workspaceId, reader),
                AssignedIssue::createdAt);
    }

    @Override
    public List<RequestedReview> findPendingReviewRequestPrs(Long workspaceId, Long accountId) {
        return own.recent(
                readable(workspaceId, accountId),
                Integer.MAX_VALUE,
                (tool, reader) -> tool.pendingReviewRequests(workspaceId, reader),
                RequestedReview::createdAt);
    }
}
