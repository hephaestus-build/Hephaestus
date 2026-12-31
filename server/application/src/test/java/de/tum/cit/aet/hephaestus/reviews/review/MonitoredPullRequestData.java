package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

/** Review scenarios on real monitored provider work, for readers that check an item's sources. */
@TestComponent
@RequiredArgsConstructor
public class MonitoredPullRequestData {
    private final ConnectionRepository connections;
    private final IdentityProviderRepository providers;
    private final RepositoryRepository repositories;
    private final RepositoryToMonitorRepository monitors;
    private final UserRepository users;
    private final IdentityRepository identities;
    private final PullRequestRepository pulls;
    private final ItemIndexService items;
    private final ItemRepository itemRows;

    /**
     * {@code seed} on an open pull request of a repository that its workspace monitors through a GitHub connection,
     * authored by {@code seed}'s account: an item whose sources a standing can check.
     */
    public ReviewIntegrationData.Scenario of(ReviewIntegrationData.Scenario seed) {
        long installation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var connection = new Connection(
                seed.workspace().getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installation, null));
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        return of(seed, IdentityProviderType.GITHUB, "https://github.com", connection.getId());
    }

    /** As above, on a merge request that the workspace reads through a GitLab connection. */
    public ReviewIntegrationData.Scenario ofGitLab(ReviewIntegrationData.Scenario seed) {
        String server = "https://gitlab.example.test";
        WorkspaceTestFixtures.connectGitLab(connections, seed.workspace(), server);
        var connection = connections.findByWorkspaceId(seed.workspace().getId()).getFirst();
        return of(seed, IdentityProviderType.GITLAB, server, connection.getId());
    }

    private ReviewIntegrationData.Scenario of(
            ReviewIntegrationData.Scenario seed, IdentityProviderType type, String server, long connection) {
        var provider = providers
                .findByTypeAndServerUrl(type, server)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, server)));
        long authorId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        // A login is unique per provider, and a test that keeps earlier rows may call this more than once.
        var author = users.saveAndFlush(TestUserFactory.createUser(authorId, "author-" + authorId, provider));
        var identity = new Identity();
        identity.setAccount(seed.account());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(author.getNativeId().toString());
        identities.saveAndFlush(identity);
        return pullRequest(seed, provider, author, connection);
    }

    /** Another pull request through the same repository connection and author. */
    @Transactional
    public ReviewIntegrationData.Scenario another(ReviewIntegrationData.Scenario seed) {
        var first = pulls.findById(Objects.requireNonNull(seed.item().getSourceId()))
                .orElseThrow();
        return pullRequest(
                seed,
                Objects.requireNonNull(first.getRepository()),
                first.getAuthor(),
                first.getNumber() + 1,
                Objects.requireNonNull(seed.item().getParentId()));
    }

    /** An open pull request in a repository that the given connection monitors. */
    ReviewIntegrationData.Scenario pullRequest(
            ReviewIntegrationData.Scenario seed, IdentityProvider provider, @Nullable User author, long connectionId) {
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("standing");
        repository.setNameWithOwner(seed.workspace().getAccountLogin() + "/standing");
        repository.setHtmlUrl(provider.getServerUrl() + "/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                seed.workspace(), connectionId, repository.getNameWithOwner(), repository.getNativeId()));
        var parent = items.importRoot(
                new ItemRegistration(seed.workspace().getId(), ScmItemEvents.REPOSITORY, repository.getId(), null),
                connectionId);
        return pullRequest(seed, repository, author, 1, parent.itemId());
    }

    private ReviewIntegrationData.Scenario pullRequest(
            ReviewIntegrationData.Scenario seed,
            Repository repository,
            @Nullable User author,
            int number,
            long parentId) {
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(repository.getProviderId());
        pull.setRepository(repository);
        pull.setNumber(number);
        pull.setTitle("Standing work");
        pull.setBody("A monitored change.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/" + number);
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull = pulls.saveAndFlush(pull);
        var item = items.upsert(
                new ItemRegistration(seed.workspace().getId(), ScmItemEvents.PULL_REQUEST, pull.getId(), parentId));
        return new ReviewIntegrationData.Scenario(
                seed.workspace(),
                seed.account(),
                seed.practice(),
                itemRows.findByIdAndWorkspaceId(item.itemId(), seed.workspace().getId())
                        .orElseThrow());
    }
}
