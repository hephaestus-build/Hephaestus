package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubDispatchScopeIntegrationTest extends BaseIntegrationTest {

    private static final String RECORDED_LOGIN = "HephaestusTest";
    private static final long REPOSITORY_NATIVE_ID = 998279771L;

    private final String login = Unique.name(RECORDED_LOGIN);
    private final String repositoryName = login + "/TestRepository";

    @Autowired
    private ApplicationContext context;

    /** A GitHub server of its own, so the recorded names and ids belong to this test alone. */
    @OwnSpy
    private IdentityProviderLookup identityProviders;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SharedEventRecorder events;

    private IdentityProvider provider;
    private Repository repository;
    private OwnInbox inbox;

    @BeforeEach
    void setUp() {
        inbox = new OwnInbox(context);
        provider = IdentityProviderFixtures.ownGitHub(providers, identityProviders);
        var organization = new Organization();
        organization.setNativeId(215361191L);
        organization.setLogin(login);
        organization.setName(login);
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization.setAvatarUrl("https://example.invalid/avatar");
        organization.setHtmlUrl("https://example.invalid/org");
        organization.setProviderId(Objects.requireNonNull(provider.getId()));
        organization = organizations.save(organization);
        var row = new Repository();
        row.setNativeId(REPOSITORY_NATIVE_ID);
        row.setName("TestRepository");
        row.setNameWithOwner(repositoryName);
        row.setHtmlUrl("https://github.com/" + repositoryName);
        row.setVisibility(Repository.Visibility.PUBLIC);
        row.setDefaultBranch("main");
        row.setCreatedAt(Instant.now());
        row.setUpdatedAt(Instant.now());
        row.setPushedAt(Instant.now());
        row.setProviderId(Objects.requireNonNull(provider.getId()));
        row.setOrganization(organization);
        repository = repositories.save(row);
    }

    @AfterEach
    void closeInbox() {
        inbox.close();
    }

    @Test
    void shouldUseTheDispatchWorkspaceWhenTwoWorkspacesShareAnAccountLogin() throws Exception {
        var other = workspace("dispatch-a", login);
        var target = workspace("dispatch-b", login);

        dispatchIssue(target);
        dispatchIssue(other);

        assertIssueAndScope(target);
    }

    @Test
    void shouldUseTheDispatchWorkspaceWhenTwoWorkspacesMonitorTheSamePersonalRepository() throws Exception {
        repository.setOrganization(null);
        repository = repositories.save(repository);
        var other = workspace("dispatch-a", "personal-a");
        var target = workspace("dispatch-b", "personal-b");
        monitor(target);
        monitor(other);

        dispatchIssue(target);
        dispatchIssue(other);

        assertIssueAndScope(target);
    }

    @Test
    void shouldKeepTeamEventsInTheDispatchWorkspaceWhenAnAccountLoginIsShared() throws Exception {
        var target = workspace("dispatch-a", login);
        workspace("dispatch-b", login);
        Team team = new Team();
        team.setProviderId(repository.getProviderId());
        team.setNativeId(14170707L);
        team.setOrganization(Objects.requireNonNull(repository.getOrganization()));
        team.setName("Moved");
        team.setSlug("moved");
        team.setHtmlUrl("https://github.com/orgs/" + login + "/teams/moved");
        long teamId = teams.saveAndFlush(team).getId();

        assertThat(handle(target.getId(), "github." + login + ".?.team", recorded("team.org.deleted")))
                .isEqualTo("DONE");

        assertThat(teams.findById(teamId)).isEmpty();
        assertThat(events.of(ScmDomainEvent.TeamDeleted.class, ScmDomainEvent.TeamDeleted::teamId, teamId))
                .singleElement()
                .satisfies(event -> assertThat(event.context().scopeId()).isEqualTo(target.getId()));
    }

    @Test
    void shouldKeepPushEventsInTheDispatchWorkspaceWhenAPersonalRepositoryIsShared() throws Exception {
        repository.setOrganization(null);
        repository = repositories.save(repository);
        var target = workspace("dispatch-a", "personal-a");
        var other = workspace("dispatch-b", "personal-b");
        monitor(target);
        monitor(other);

        var payload = (ObjectNode) mapper.readTree(recorded("push"));
        payload.put("ref", "refs/heads/main");
        assertThat(handle(
                        target.getId(), "github." + login + ".TestRepository.push", mapper.writeValueAsBytes(payload)))
                .isEqualTo("DONE");

        assertThat(commits.findByShaAndRepositoryId("5e25fac12d5c56488a01b1e4375828fe7d30d64e", repository.getId()))
                .isPresent();
        assertThat(events.of(
                        ScmDomainEvent.CommitCreated.class,
                        event -> event.commit().repositoryId(),
                        repository.getId()))
                .singleElement()
                .satisfies(event -> assertThat(event.context().scopeId()).isEqualTo(target.getId()));
    }

    @Test
    @ResourceLock(OwnInbox.INSTALLATION_EVENTS)
    void shouldNotInferAWorkspaceForAnUnscopedDispatch() throws Exception {
        workspace("dispatch-a", login);
        workspace("dispatch-b", login);
        OwnInbox.forgetInstallationEvents(jdbc);
        String delivery = Unique.name("delivery");
        inbox.ownDelivery(delivery);
        inbox.store()
                .store(List.of(new InboxArrivals.Arrival(
                        null,
                        IntegrationKind.GITHUB,
                        "github." + login + ".TestRepository.issues",
                        delivery,
                        false,
                        Map.of(),
                        recorded("issues.opened"))));
        assertThat(inbox.consumer().claimAndHandle()).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM provider_event WHERE delivery_key = ?", String.class, delivery))
                .isEqualTo("DONE");

        var issue = issues.findByRepositoryIdAndNumber(repository.getId(), 20).orElseThrow();
        assertThat(events.of(
                        ScmDomainEvent.IssueCreated.class,
                        event -> event.issue().id(),
                        issue.getId()))
                .singleElement()
                .satisfies(event -> assertThat(event.context().scopeId()).isNull());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldScopeARelatedIssueOnlyWhenTheDeliveringWorkspaceMonitorsItsRepository(boolean monitoredHere)
            throws Exception {
        var target = workspace("dispatch-a", login);
        var other = workspace("dispatch-b", login);
        var related = new Repository();
        related.setNativeId(REPOSITORY_NATIVE_ID + 1);
        related.setName("Related");
        related.setNameWithOwner(login + "/Related");
        related.setHtmlUrl("https://github.com/" + login + "/Related");
        related.setVisibility(Repository.Visibility.PUBLIC);
        related.setCreatedAt(Instant.now());
        related.setUpdatedAt(Instant.now());
        related.setProviderId(repository.getProviderId());
        related = repositories.save(related);
        monitor(target);
        monitors.save(
                WorkspaceTestFixtures.repositoryMonitor(other, related.getNameWithOwner(), related.getNativeId()));
        if (monitoredHere) {
            monitors.save(
                    WorkspaceTestFixtures.repositoryMonitor(target, related.getNameWithOwner(), related.getNativeId()));
        }
        var payload = (ObjectNode) mapper.readTree(recorded("sub_issues.sub_issue_added"));
        var relatedRef = (ObjectNode) payload.path("sub_issue_repo");
        relatedRef.put("id", related.getNativeId());
        relatedRef.put("full_name", related.getNameWithOwner());

        assertThat(handle(
                        target.getId(),
                        "github." + login + ".TestRepository.sub_issues",
                        mapper.writeValueAsBytes(payload)))
                .isEqualTo("DONE");

        var issue = issues.findByRepositoryIdAndNumber(related.getId(), 21).orElseThrow();
        assertThat(events.of(
                        ScmDomainEvent.IssueCreated.class,
                        event -> event.issue().id(),
                        issue.getId()))
                .singleElement()
                .satisfies(event ->
                        assertThat(event.context().scopeId()).isEqualTo(monitoredHere ? target.getId() : null));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM activity_event WHERE workspace_id = ? AND repository_id = ? AND target_type = 'issue' AND target_id = ?",
                        Long.class,
                        target.getId(),
                        related.getId(),
                        issue.getId()))
                .isEqualTo(monitoredHere ? 1L : 0L);
    }

    /** The recorded payload with the login of this test. */
    private byte[] recorded(String event) throws IOException {
        return new ClassPathResource("github/" + event + ".json")
                .getContentAsString(StandardCharsets.UTF_8)
                .replace(RECORDED_LOGIN, login)
                .getBytes(StandardCharsets.UTF_8);
    }

    private String handle(Long workspaceId, String subject, byte[] payload) {
        return StoredEventHandling.handle(inbox.store(), inbox.consumer(), jdbc, workspaceId, subject, payload);
    }

    private Workspace workspace(String slug, String login) {
        long installation = Unique.id();
        var workspace = workspaces.save(WorkspaceTestFixtures.installationWorkspace(installation, login)
                .withSlug(Unique.name(slug))
                .build());
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, installation, provider.getServerUrl());
        inbox.ownWorkspace(workspace.getId());
        return workspace;
    }

    private void monitor(Workspace workspace) {
        var row = new RepositoryToMonitor();
        row.setWorkspace(workspace);
        row.setNativeId(REPOSITORY_NATIVE_ID);
        row.setNameWithOwner(repositoryName);
        monitors.save(row);
    }

    private void dispatchIssue(Workspace workspace) throws Exception {
        assertThat(handle(workspace.getId(), "github." + login + ".TestRepository.issues", recorded("issues.opened")))
                .isEqualTo("DONE");
    }

    private void assertIssueAndScope(Workspace workspace) {
        var issue = issues.findByRepositoryIdAndNumber(repository.getId(), 20).orElseThrow();
        assertThat(events.of(
                        ScmDomainEvent.IssueCreated.class,
                        event -> event.issue().id(),
                        issue.getId()))
                .singleElement()
                .satisfies(event -> assertThat(event.context().scopeId()).isEqualTo(workspace.getId()));
    }
}
