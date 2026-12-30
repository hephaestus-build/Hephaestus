package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck.WORDS;
import static de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck.insert;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.AppInstallationCredential;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** What the admin reads before a GitHub or GitLab disconnect is what the disconnect does. */
class ScmDisconnectEffectsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final long INSTALLATION = 5_001L;

    @Autowired
    private DisconnectErasureCheck check;

    @Autowired
    private List<ConnectionStrategy> strategies;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private JdbcTemplate jdbc;

    private long nextId = 880_301L;

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldEraseExactlyWhatItDeclaresWhenAnAdminDisconnectsTheSource(IntegrationKind kind) {
        boolean github = IntegrationKind.GITHUB.equals(kind);
        IdentityProvider provider = github ? ensureGitHubProvider() : ensureGitLabProvider();
        Workspace workspace = github
                ? WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(INSTALLATION, "acme"),
                        INSTALLATION)
                : WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace("acme"),
                        provider.getServerUrl());
        long workspaceId = workspace.getId();
        Connection connection = connections.findByWorkspaceId(workspaceId).getFirst();
        connection.setCredentials(
                github ? new AppInstallationCredential(INSTALLATION, "app") : new BearerToken("glpat-effects", null),
                credentials);
        connection = connections.saveAndFlush(connection);
        long person = Objects.requireNonNull(persistAccount("Source admin").getId());
        long contributor = persistUser("contributor").getId();

        Repository repository = persistRepository(provider, "acme/own");
        monitor(workspace, repository);
        PullRequest pullRequest = pullRequests.save(work(new PullRequest(), repository, WORDS));
        seedPullRequest(provider, repository, pullRequest, contributor);
        seedOrganization(workspace, provider, repository, contributor);
        seedReaderAndActivity(workspaceId, provider, repository);
        check.seedReview(workspace, person, "scm.pull_request", pullRequest.getId(), connection.getId());
        insert(
                "item_event",
                Map.of(
                        "workspace_id",
                        workspaceId,
                        "item_id",
                        Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT id FROM item WHERE workspace_id = ? AND kind = 'scm.pull_request'",
                                Long.class,
                                workspaceId)),
                        "name",
                        "scm.pull_request.opened",
                        "found_by",
                        "SYNC",
                        "item_version",
                        "v1",
                        "evidence",
                        "{\"title\":\"" + WORDS + "\"}"));
        check.seedSync(workspaceId, Objects.requireNonNull(connection.getId()), kind);
        shareRepositoryWithAnotherWorkspace(workspace, provider);

        var tables = DisconnectErasureCheck.derivedTables();
        tables.put(
                Erased.WORK,
                Set.of(
                        "repository",
                        "label",
                        "milestone",
                        "issue",
                        "issue_label",
                        "issue_assignee",
                        "issue_blocking",
                        "issue_comment",
                        "deleted_item",
                        "pull_request_closing_issue",
                        "pull_request_requested_reviewers",
                        "pull_request_requested_team",
                        "pull_request_review",
                        "pull_request_review_comment",
                        "pull_request_review_thread",
                        "git_commit",
                        "commit_contributor",
                        "commit_file_change",
                        "commit_identity_resolution",
                        "commit_pull_request",
                        "item_event"));
        tables.put(
                Erased.REPOSITORIES,
                Set.of(
                        "repository_to_monitor",
                        "resource_reader",
                        "review_scope_repository",
                        "repository_collaborator"));
        tables.put(
                Erased.TEAMS,
                Set.of(
                        "team",
                        "team_membership",
                        "team_repository_permission",
                        "organization_membership",
                        "workspace_organization",
                        "workspace_team_settings",
                        "workspace_team_label_filter",
                        "workspace_team_repository_settings"));
        tables.put(Erased.ACTIVITY, Set.of("activity_event"));
        var kept = DisconnectErasureCheck.keptEverywhere();
        kept.put(Kept.OTHER_RESULTS, check.seedOtherReview(workspace, person, "chat.thread"));
        kept.put(Kept.SHARED_WORK, "SELECT count(*) FROM issue WHERE title = 'Shared issue'");

        ConnectionStrategy strategy = strategies.stream()
                .filter(candidate -> candidate.kind().equals(kind))
                .findFirst()
                .orElseThrow();
        check.verify(connection, strategy, github, person, tables, kept);
    }

    /** The first workspace follows the repository too: its disconnect must leave the other workspace's copy. */
    private void shareRepositoryWithAnotherWorkspace(Workspace workspace, IdentityProvider provider) {
        Repository shared = persistRepository(provider, "acme/shared");
        issues.save(work(new Issue(), shared, "Shared issue"));
        monitor(workspace, shared);
        // A workspace keeps a repository only while it has an active connection to its provider.
        Workspace other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("keeps-shared-work"));
        if (provider.getType() == IdentityProviderType.GITHUB) {
            WorkspaceTestFixtures.connectGitHubApp(connections, other, INSTALLATION + 1);
        } else {
            WorkspaceTestFixtures.connectGitLab(connections, other, provider.getServerUrl());
        }
        monitor(other, shared);
    }

    private void seedPullRequest(
            IdentityProvider provider, Repository repository, PullRequest pullRequest, long contributor) {
        long request = pullRequest.getId();
        long source = Objects.requireNonNull(provider.getId());
        insert(
                "repository_collaborator",
                Map.of("repository_id", repository.getId(), "user_id", contributor, "permission", "READ"));
        long label = nextId++;
        insert(
                "label",
                Map.of("id", label, "native_id", label, "provider_id", source, "repository_id", repository.getId()));
        insert("issue_label", Map.of("issue_id", request, "label_id", label));
        long milestone = nextId++;
        insert(
                "milestone",
                Map.of(
                        "id",
                        milestone,
                        "native_id",
                        milestone,
                        "provider_id",
                        source,
                        "repository_id",
                        repository.getId(),
                        "number",
                        1,
                        "state",
                        "OPEN",
                        "description",
                        WORDS));
        insert("issue_assignee", Map.of("issue_id", request, "user_id", contributor));
        insert("deleted_item", Map.of("repository_id", repository.getId(), "kind", "NOTE", "native_id", nextId++));
        long comment = nextId++;
        insert(
                "issue_comment",
                Map.of(
                        "id",
                        comment,
                        "native_id",
                        comment,
                        "provider_id",
                        source,
                        "issue_id",
                        request,
                        "author_id",
                        contributor,
                        "body",
                        WORDS));
        long review = nextId++;
        insert(
                "pull_request_review",
                Map.of(
                        "id",
                        review,
                        "native_id",
                        review,
                        "provider_id",
                        source,
                        "pull_request_id",
                        request,
                        "author_id",
                        contributor,
                        "state",
                        "APPROVED",
                        "body",
                        WORDS));
        long thread = nextId++;
        insert(
                "pull_request_review_thread",
                Map.of(
                        "id",
                        thread,
                        "native_id",
                        thread,
                        "provider_id",
                        source,
                        "pull_request_id",
                        request,
                        "state",
                        "UNRESOLVED"));
        long note = nextId++;
        insert(
                "pull_request_review_comment",
                Map.of(
                        "id",
                        note,
                        "native_id",
                        note,
                        "provider_id",
                        source,
                        "pull_request_id",
                        request,
                        "review_id",
                        review,
                        "thread_id",
                        thread,
                        "author_id",
                        contributor,
                        "body",
                        WORDS));
        insert(
                "git_commit",
                Map.of(
                        "id",
                        nextId++,
                        "repository_id",
                        repository.getId(),
                        "author_id",
                        contributor,
                        "sha",
                        "0123456789abcdef0123456789abcdef01234567",
                        "message",
                        WORDS));
    }

    private void seedOrganization(
            Workspace workspace, IdentityProvider provider, Repository repository, long contributor) {
        Organization organization = new Organization();
        organization.setNativeId(nextId++);
        organization.setLogin("acme");
        organization.setName("Acme");
        organization.setProviderId(Objects.requireNonNull(provider.getId()));
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization = organizations.save(organization);
        Workspace managed = workspaces.findById(workspace.getId()).orElseThrow();
        workspaces.save(managed);
        WorkspaceTestFixtures.linkOrganization(managed, organization.getId());
        insert(
                "organization_membership",
                Map.of("organization_id", organization.getId(), "user_id", contributor, "role", "MEMBER"));

        Team team = new Team();
        team.setNativeId(nextId++);
        team.setProviderId(Objects.requireNonNull(provider.getId()));
        team.setName("backend");
        team.setSlug("backend");
        team.setOrganization(organization);
        team.setHtmlUrl(provider.getServerUrl() + "/orgs/acme/teams/backend");
        team.setCreatedAt(Instant.now());
        team.setUpdatedAt(Instant.now());
        team = teams.save(team);
        insert("team_membership", Map.of("team_id", team.getId(), "user_id", contributor, "role", "MEMBER"));
        insert(
                "team_repository_permission",
                Map.of("team_id", team.getId(), "repository_id", repository.getId(), "permission", "READ"));
    }

    private void seedReaderAndActivity(long workspaceId, IdentityProvider provider, Repository repository) {
        var monitor = monitors.findByWorkspaceId(workspaceId).getFirst();
        insert(
                "resource_reader",
                Map.of(
                        "id",
                        nextId++,
                        "workspace_id",
                        workspaceId,
                        "repository_to_monitor_id",
                        monitor.getId(),
                        "provider_id",
                        Objects.requireNonNull(provider.getId()),
                        "reader_native_id",
                        77L));
        insert(
                "activity_event",
                Map.of(
                        "workspace_id",
                        workspaceId,
                        "connection_id",
                        monitor.getConnectionId(),
                        "repository_id",
                        repository.getId(),
                        "event_key",
                        "effects:" + repository.getId(),
                        "event_type",
                        "PULL_REQUEST_OPENED"));
    }

    private void monitor(Workspace workspace, Repository repository) {
        monitors.save(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
    }

    private Repository persistRepository(IdentityProvider provider, String nameWithOwner) {
        Repository repository = new Repository();
        repository.setNativeId(nextId++);
        repository.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl(provider.getServerUrl() + "/" + nameWithOwner);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setPushedAt(Instant.now());
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        return repositories.save(repository);
    }

    private <T extends Issue> T work(T item, Repository repository, String title) {
        item.setNativeId(nextId++);
        item.setNumber(1);
        item.setTitle(title);
        item.setState(Issue.State.OPEN);
        item.setHtmlUrl(repository.getHtmlUrl() + "/work/1");
        item.setCreatedAt(Instant.now());
        item.setUpdatedAt(Instant.now());
        item.setProviderId(repository.getProviderId());
        item.setRepository(repository);
        return item;
    }
}
