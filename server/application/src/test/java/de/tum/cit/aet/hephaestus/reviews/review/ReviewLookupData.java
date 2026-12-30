package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

@TestComponent
@RequiredArgsConstructor
public class ReviewLookupData {
    private final ConnectionRepository connections;
    private final IdentityProviderRepository providers;
    private final RepositoryRepository repositories;
    private final RepositoryToMonitorRepository monitors;
    private final IssueRepository issues;
    private final ItemIndexService index;

    @Transactional
    public ItemRef work(Workspace workspace, IdentityProviderType type, boolean pullRequest) {
        return register(workspace, mirror(workspace, type, pullRequest), pullRequest);
    }

    public String url(ItemRef item) {
        var work = issues.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        return Objects.requireNonNull(work.getHtmlUrl());
    }

    /** The same mirrored work, monitored and indexed by another workspace with its own connection to the provider. */
    @Transactional
    public ItemRef monitorToo(Workspace workspace, IdentityProviderType type, Mirrored mirrored, boolean pullRequest) {
        long connectionId = connect(workspace, type);
        monitors.saveAndFlush(monitor(workspace, connectionId, mirrored.repository()));
        return register(workspace, mirrored, pullRequest, connectionId);
    }

    /** A workspace whose only active connection is an Outline server, so no source provider answers for it. */
    @Transactional
    public void connectOutline(Workspace workspace) {
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://docs.example.test", "https://docs.example.test"));
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
    }

    /** Indexes mirrored work as the workspace's item, as the events of a sync do. */
    @Transactional
    public ItemRef register(Workspace workspace, Mirrored mirrored, boolean pullRequest) {
        return register(workspace, mirrored, pullRequest, mirrored.connectionId());
    }

    private ItemRef register(Workspace workspace, Mirrored mirrored, boolean pullRequest, long connectionId) {
        var parent = index.importRoot(
                new ItemRegistration(
                        workspace.getId(),
                        ScmItemEvents.REPOSITORY,
                        mirrored.repository().getId(),
                        null,
                        null),
                connectionId);
        return index.upsert(new ItemRegistration(
                workspace.getId(),
                pullRequest ? ScmItemEvents.PULL_REQUEST : ScmItemEvents.ISSUE,
                mirrored.workId(),
                parent.itemId(),
                null));
    }

    private static RepositoryToMonitor monitor(Workspace workspace, long connectionId, Repository repository) {
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(connectionId);
        monitor.setProviderId(repository.getProviderId());
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(repository.getNativeId());
        return monitor;
    }

    private static String server(IdentityProviderType type) {
        return type == IdentityProviderType.GITHUB ? "https://github.com" : "https://gitlab.example.test";
    }

    private long connect(Workspace workspace, IdentityProviderType type) {
        String server = server(type);
        var kind = IntegrationKind.fromName(type.name());
        ConnectionConfig config = type == IdentityProviderType.GITHUB
                ? new GitHubAppConfig(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), null, server)
                : new GitLabConfig(server, 42L, null);
        var connection = new Connection(workspace.getId(), kind, config);

        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection).getId();
    }

    /** Monitored, mirrored work that no event has indexed yet, as a sync leaves work another workspace mirrored. */
    @Transactional
    public Mirrored mirror(Workspace workspace, IdentityProviderType type, boolean pullRequest) {
        String server = server(type);
        long connectionId = connect(workspace, type);
        var provider = providers
                .findByTypeAndServerUrl(type, server)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, server)));
        var repository = new Repository();
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setName("project");
        repository.setNameWithOwner(workspace.getWorkspaceSlug() + "/project");
        repository.setHtmlUrl(server + "/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);
        var monitor = monitors.saveAndFlush(monitor(workspace, connectionId, repository));
        Issue work;
        if (pullRequest) {
            var pull = new PullRequest();
            pull.setBaseRefOid("a".repeat(40));
            pull.setHeadRefOid("b".repeat(40));
            pull.setBaseRefName("main");
            pull.setHeadRefName("topic");
            work = pull;
        } else work = new Issue();
        work.setProviderId(Objects.requireNonNull(provider.getId()));
        work.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        work.setRepository(repository);
        work.setNumber(5);
        work.setTitle("Reviewed work");
        work.setBody("Description");
        work.setState(Issue.State.OPEN);
        work.setCreatedAt(Instant.now());
        work.setUpdatedAt(Instant.now());
        String route = type == IdentityProviderType.GITHUB
                ? (pullRequest ? "/pull/" : "/issues/")
                : (pullRequest ? "/-/merge_requests/" : "/-/issues/");
        String url = repository.getHtmlUrl() + route + work.getNumber();
        work.setHtmlUrl(url);
        work = issues.saveAndFlush(work);
        return new Mirrored(monitor.getId(), connectionId, repository, work.getId(), url);
    }

    public record Mirrored(long monitorId, long connectionId, Repository repository, long workId, String url) {}
}
