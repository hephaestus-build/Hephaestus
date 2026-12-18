package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.test.util.ReflectionTestUtils;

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
        long item = pullRequest(seed.workspace(), seed.account());
        return new ReviewIntegrationData.Scenario(
                seed.workspace(),
                seed.account(),
                seed.practice(),
                itemRows.findByIdAndWorkspaceId(item, seed.workspace().getId()).orElseThrow());
    }

    /**
     * An open pull request of a repository that {@code workspace} monitors through a GitHub connection, authored by
     * {@code account}: an item whose sources the current source check permits.
     *
     * @return the pull request's item id
     */
    public long pullRequest(Workspace workspace, Account account) {
        long installation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                Long.toString(installation),
                new ConnectionConfig.GitHubAppConfig(installation, workspace.getAccountLogin(), null, Set.of()));
        ReflectionTestUtils.setField(connection, "state", IntegrationState.ACTIVE);
        connections.saveAndFlush(connection);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProvider(provider);
        repository.setName("standing");
        repository.setNameWithOwner(workspace.getAccountLogin() + "/standing");
        repository.setHtmlUrl("https://github.com/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(Instant.now());
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        long authorId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        // A login is unique per provider, and a test that keeps earlier rows may call this more than once.
        var author = users.saveAndFlush(TestUserFactory.createUser(authorId, "author-" + authorId, provider));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(author.getNativeId().toString());
        identities.saveAndFlush(identity);
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProvider(provider);
        pull.setRepository(repository);
        pull.setNumber(1);
        pull.setTitle("Standing work");
        pull.setBody("A monitored change.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/1");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull = pulls.saveAndFlush(pull);
        var parent = items.upsert(
                new ItemRegistration(workspace.getId(), ScmItemEvents.REPOSITORY, repository.getId(), null, null));
        return items.upsert(new ItemRegistration(
                        workspace.getId(), ScmItemEvents.PULL_REQUEST, pull.getId(), parent.itemId(), null))
                .itemId();
    }
}
