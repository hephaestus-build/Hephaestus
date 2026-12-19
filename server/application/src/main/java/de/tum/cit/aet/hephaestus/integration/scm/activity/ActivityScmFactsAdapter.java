package de.tum.cit.aet.hephaestus.integration.scm.activity;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.ScmMemberRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ActivityScmFactsAdapter implements ActivityScmFacts {
    private final UserRepository users;
    private final RepositoryRepository repositories;
    private final ScmMemberRepository members;
    private final TeamRepository teams;
    private final PullRequestReviewThreadRepository threads;
    private final RepositoryCollaboratorRepository collaborators;
    private final AccountIdentityQuery identities;
    private final IdentityProviderLookup providers;

    @Override
    public Optional<User> user(long userId) {
        return users.findById(userId);
    }

    @Override
    public List<User> users(Collection<Long> userIds) {
        return users.findAllById(userIds);
    }

    @Override
    public User userReference(long userId) {
        return users.getReferenceById(userId);
    }

    @Override
    public Repository repositoryReference(long repositoryId) {
        return repositories.getReferenceById(repositoryId);
    }

    @Override
    public Optional<User> member(long workspaceId, String login, long providerId) {
        return members.findMemberByLogin(workspaceId, login, providerId);
    }

    @Override
    public List<Team> organizationTeams(String organization, long providerId) {
        return teams.findAllByOrganizationIgnoreCaseAndProviderId(organization, providerId);
    }

    @Override
    public Set<Long> readByAll(Collection<Long> repositoryIds, Collection<Long> accountIds) {
        if (repositoryIds.isEmpty() || accountIds.isEmpty()) return Set.of();
        Set<Long> accounts = Set.copyOf(accountIds);
        Map<Long, Map<Long, Long>> usersByProvider = new HashMap<>();
        identities
                .activeLinksForAccounts(accounts)
                .forEach((account, links) -> links.stream()
                        .filter(link -> link.teamKey().isEmpty())
                        .forEach(link -> nativeId(link.providerUserKey())
                                .ifPresent(nativeId -> usersByProvider
                                        .computeIfAbsent(link.providerId(), _ -> new HashMap<>())
                                        .put(account, nativeId))));
        Set<Long> readable = new HashSet<>();
        usersByProvider.forEach((provider, users) -> {
            if (!users.keySet().containsAll(accounts)) return;
            var reading = providers
                    .findById(provider)
                    .map(found -> RepositoryCollaborator.Permission.readingWork(found.type()))
                    .orElse(Set.of());
            if (reading.isEmpty()) return;
            Set<Long> nativeIds = Set.copyOf(users.values());
            readable.addAll(collaborators.findReadByAll(repositoryIds, provider, nativeIds, reading, nativeIds.size()));
        });
        return readable;
    }

    /** A git provider keys its users by a numeric id; any other key names no collaborator. */
    private static Optional<Long> nativeId(String providerUserKey) {
        try {
            return Optional.of(Long.parseLong(providerUserKey));
        } catch (NumberFormatException _) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<ThreadFacts> reviewThread(long threadId) {
        return threads.findById(threadId).map(thread -> {
            var pullRequest = thread.getPullRequest();
            var resolvedBy = thread.getResolvedBy();
            var author = pullRequest == null ? null : pullRequest.getAuthor();
            return new ThreadFacts(
                    pullRequest == null || pullRequest.getRepository() == null
                            ? null
                            : pullRequest.getRepository().getId(),
                    resolvedBy == null ? null : resolvedBy.getId(),
                    author == null ? null : author.getId());
        });
    }
}
