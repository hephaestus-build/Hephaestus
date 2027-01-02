package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.OpeningAssertions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubDispatchScopeIntegrationTest extends BaseIntegrationTest {

    private static final String LOGIN = "HephaestusTest";
    private static final String REPOSITORY = LOGIN + "/TestRepository";
    private static final long REPOSITORY_NATIVE_ID = 998279771L;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private ProviderEventStore store;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectedRepositoryRepository monitors;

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
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private SharedEventRecorder events;

    private Repository repository;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        events.clear();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var organization = new Organization();
        organization.setNativeId(215361191L);
        organization.setLogin(LOGIN);
        organization.setName(LOGIN);
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization.setAvatarUrl("https://example.invalid/avatar");
        organization.setHtmlUrl("https://example.invalid/org");
        organization.setServerId(Objects.requireNonNull(provider.getId()));
        organization = organizations.save(organization);
        var row = new Repository();
        row.setNativeId(REPOSITORY_NATIVE_ID);
        row.setName("TestRepository");
        row.setNameWithOwner(REPOSITORY);
        row.setHtmlUrl("https://github.com/" + REPOSITORY);
        row.setVisibility(Repository.Visibility.PUBLIC);
        row.setDefaultBranch("main");
        row.setCreatedAt(Instant.now());
        row.setUpdatedAt(Instant.now());
        row.setServerId(Objects.requireNonNull(provider.getId()));
        row.setOrganization(organization);
        repository = repositories.save(row);
    }

    @Test
    void shouldUseTheDispatchWorkspaceWhenTwoWorkspacesShareAnAccountLogin() throws Exception {
        var other = workspace("dispatch-a", LOGIN);
        var target = workspace("dispatch-b", LOGIN);

        dispatchIssue(target);
        dispatchIssue(other);

        assertEachDeliveryHasItsScope(target, other);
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

        assertEachDeliveryHasItsScope(target, other);
        // Both deliveries offer the opening, and each workspace records it once.
        for (var workspace : List.of(target, other)) {
            new OpeningAssertions(jdbc, workspace.getId(), "github.pull_request", "github.issue")
                    .assertOpenings(false, 1);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentEdit(
            boolean reverse,
            @Autowired OrganizationJobs jobs,
            @Autowired TransactionTemplate transactions,
            @Autowired ProviderUserRepository users)
            throws Exception {
        var first = workspace("dispatch-a", LOGIN);
        var second = workspace("dispatch-b", LOGIN);
        monitor(first);
        monitor(second);
        dispatchIssue(first);
        dispatchIssue(second);
        long a = first.getId();
        long b = second.getId();
        byte[] content = new ClassPathResource("integrations/github/issues.edited.json").getContentAsByteArray();
        var edit = mapper.readTree(content);
        var arrivals = List.of(a, b).stream()
                .map(id -> new InboxArrivals.Arrival(
                        id,
                        IntegrationKind.GITHUB,
                        "github.HephaestusTest.TestRepository.issues",
                        "shared-edit",
                        false,
                        ProviderEvents.details(),
                        content))
                .toList();
        assertThat(store.store(arrivals)).isEqualTo(2);

        // A login conflict rolls back the whole delivery. Only the inbox can put it back into the queue.
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            transactions.executeWithoutResult(status -> {
                users.acquireLoginLock(
                        edit.path("issue").path("user").path("login").asString(), repository.getServerId());
                var attempts = arrivals.stream()
                        .map(arrival ->
                                CompletableFuture.supplyAsync(() -> StoredEventHandling.claimOne(consumer, jobs), pool))
                        .toList();
                for (var attempt : attempts)
                    assertThat(attempt.orTimeout(30, TimeUnit.SECONDS).join()).isTrue();
            });
        }
        assertThat(editObservers()).isEmpty();
        // Advance the inbox clock for one workspace at a time, without changing its lease or retry state.
        assertThat(jdbc.update("""
                UPDATE provider_event SET available_at='infinity'
                WHERE delivery_key='shared-edit' AND state='QUEUED' AND lock_wait_started_at IS NOT NULL
                  AND failures=0 AND attempt=1
                """)).isEqualTo(2);
        long earlier = reverse ? b : a;
        retry(earlier, jobs);
        assertThat(editObservers()).containsExactly(earlier);
        retry(reverse ? a : b, jobs);
        assertThat(jdbc.queryForList("""
                SELECT workspace_id FROM provider_event
                WHERE delivery_key='shared-edit' AND state='DONE' AND failures=0 AND attempt=2
                """, Long.class)).containsExactlyInAnyOrder(a, b);
        assertThat(editObservers()).containsExactlyInAnyOrder(a, b);
    }

    private void retry(long workspace, OrganizationJobs jobs) {
        assertThat(jdbc.update("""
                UPDATE provider_event SET available_at=clock_timestamp()
                WHERE workspace_id=? AND delivery_key='shared-edit' AND state='QUEUED'
                """, workspace)).isOne();
        assertThat(StoredEventHandling.claimOne(consumer, jobs)).isTrue();
    }

    private List<@Nullable Long> editObservers() {
        return jdbc.queryForList("SELECT workspace_id FROM item_event WHERE name='github.issue.updated'", Long.class);
    }

    @Test
    void shouldKeepTeamEventsInTheDispatchWorkspaceWhenAnAccountLoginIsShared() throws Exception {
        var target = workspace("dispatch-a", LOGIN);
        workspace("dispatch-b", LOGIN);
        Team team = new Team();
        team.setServerId(repository.getServerId());
        team.setNativeId(14170707L);
        team.setOrganization(Objects.requireNonNull(repository.getOrganization()));
        team.setName("Moved");
        team.setSlug("moved");
        team.setHtmlUrl("https://github.com/orgs/" + LOGIN + "/teams/moved");
        long teamId = teams.saveAndFlush(team).getId();

        assertThat(StoredEventHandling.handle(
                        store,
                        consumer,
                        jdbc,
                        target.getId(),
                        "github.HephaestusTest.?.team",
                        new ClassPathResource("integrations/github/team.org.deleted.json").getContentAsByteArray()))
                .isEqualTo("DONE");

        assertThat(teams.findById(teamId)).isEmpty();
    }

    @Test
    void shouldKeepPushEventsInTheDispatchWorkspaceWhenAPersonalRepositoryIsShared() throws Exception {
        repository.setOrganization(null);
        repository = repositories.save(repository);
        var target = workspace("dispatch-a", "personal-a");
        var other = workspace("dispatch-b", "personal-b");
        monitor(target);
        monitor(other);

        var payload = (ObjectNode)
                mapper.readTree(new ClassPathResource("integrations/github/push.json").getContentAsByteArray());
        payload.put("ref", "refs/heads/main");
        assertThat(StoredEventHandling.handle(
                        store,
                        consumer,
                        jdbc,
                        target.getId(),
                        "github.HephaestusTest.TestRepository.push",
                        mapper.writeValueAsBytes(payload)))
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
    void shouldNotInferAWorkspaceForAnUnscopedDispatch() throws Exception {
        workspace("dispatch-a", LOGIN);
        workspace("dispatch-b", LOGIN);
        assertThat(StoredEventHandling.handle(
                        store,
                        consumer,
                        jdbc,
                        null,
                        "github.HephaestusTest.TestRepository.issues",
                        new ClassPathResource("integrations/github/issues.opened.json").getContentAsByteArray()))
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
        var target = workspace("dispatch-a", LOGIN);
        var other = workspace("dispatch-b", LOGIN);
        var related = new Repository();
        related.setNativeId(REPOSITORY_NATIVE_ID + 1);
        related.setName("Related");
        related.setNameWithOwner(LOGIN + "/Related");
        related.setHtmlUrl("https://github.com/" + LOGIN + "/Related");
        related.setVisibility(Repository.Visibility.PUBLIC);
        related.setCreatedAt(Instant.now());
        related.setUpdatedAt(Instant.now());
        related.setServerId(repository.getServerId());
        related = repositories.save(related);
        monitor(target);
        monitors.save(connectedRepository(other, related.getNameWithOwner(), related.getNativeId()));
        if (monitoredHere) {
            monitors.save(connectedRepository(target, related.getNameWithOwner(), related.getNativeId()));
        }
        var payload = (ObjectNode) mapper.readTree(
                new ClassPathResource("integrations/github/sub_issues.sub_issue_added.json").getContentAsByteArray());
        var relatedRef = (ObjectNode) payload.path("sub_issue_repo");
        relatedRef.put("id", related.getNativeId());
        relatedRef.put("full_name", related.getNameWithOwner());

        assertThat(StoredEventHandling.handle(
                        store,
                        consumer,
                        jdbc,
                        target.getId(),
                        "github.HephaestusTest.TestRepository.sub_issues",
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
    }

    private Workspace workspace(String slug, String login) {
        long installation = slug.equals("dispatch-a") ? 10001L : 10002L;
        return WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, login).withSlug(slug),
                installation);
    }

    private void monitor(Workspace workspace) {
        monitors.save(connectedRepository(
                workspace, WorkspaceTestFixtures.sourceId(workspace.getId()), REPOSITORY, REPOSITORY_NATIVE_ID));
    }

    private void dispatchIssue(Workspace workspace) throws Exception {
        assertThat(StoredEventHandling.handle(
                        store,
                        consumer,
                        jdbc,
                        workspace.getId(),
                        "github.HephaestusTest.TestRepository.issues",
                        new ClassPathResource("integrations/github/issues.opened.json").getContentAsByteArray()))
                .isEqualTo("DONE");
    }

    private void assertEachDeliveryHasItsScope(Workspace first, Workspace second) {
        var issue = issues.findByRepositoryIdAndNumber(repository.getId(), 20).orElseThrow();
        assertThat(events.of(
                        ScmDomainEvent.IssueCreated.class,
                        event -> event.issue().id(),
                        issue.getId()))
                .extracting(event -> event.context().scopeId())
                .containsExactly(first.getId(), second.getId());
    }
}
