package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.dto.GitHubInstallationRepositoriesEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class GitHubInstallationRepositoriesEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubInstallationRepositoriesEventHandler handler;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectedRepositoryRepository monitorRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private UnusedRepositories unusedRepositories;

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    private Workspace setupTestWorkspace(Long installationId, String login) {
        // Create GitHub provider
        IdentityProvider gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        // Create organization
        Organization org = new Organization();
        org.setNativeId(215361191L);
        org.setLogin(login);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org.setHtmlUrl("https://github.com/" + login);
        org.setServerId(Objects.requireNonNull(gitProvider.getId()));
        org = organizationRepository.save(org);

        // Create workspace + matching ACTIVE GitHub App Connection in one shot.
        // Provider classification + installation id come from the Connection registry,
        // not from legacy Workspace columns.
        WorkspaceTestFixtures.WorkspaceBuilder builder = WorkspaceTestFixtures.installationWorkspace(
                        installationId, login)
                .withSlug(login.toLowerCase(Locale.ROOT))
                .withAccountType(AccountType.ORG);
        Workspace saved = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaceRepository, connectionRepository, builder, installationId);
        WorkspaceTestFixtures.linkOrganization(saved, org.getId());
        // An activation stores the server of the connection, which each stored repository refers to.
        WorkFixtures.registerServer(saved.getId(), WorkspaceTestFixtures.sourceId(saved.getId()));
        return workspaceRepository.save(saved);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("installation.installation_repositories");
    }

    @Test
    void shouldHandleAddedEvent() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.added");
        Workspace workspace = setupTestWorkspace(required(event.installation()).id(), "HephaestusTest");

        deliver(workspace, event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("added");
    }

    @Test
    void shouldStopMonitoringTheRepositoriesThatGitHubRemovedFromTheConnectedInstallation() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.removed");
        Workspace workspace = setupTestWorkspace(required(event.installation()).id(), "HephaestusTest");
        monitorRemovedRepositories(workspace, event);

        deliver(workspace, event);

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    @Test
    void shouldStopMonitoringTheRemovedRepositoriesAlsoWhileTheWorkspaceIsSuspended() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.removed");
        Workspace workspace = setupTestWorkspace(required(event.installation()).id(), "HephaestusTest");
        monitorRemovedRepositories(workspace, event);
        workspace.suspend();
        workspaceRepository.saveAndFlush(workspace);

        deliver(workspace, event);

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    @Test
    void shouldMonitorTheAddedRepositoriesAlsoWhileTheWorkspaceIsSuspended() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.added");
        Workspace workspace = setupTestWorkspace(required(event.installation()).id(), "HephaestusTest");
        workspace.suspend();
        workspaceRepository.saveAndFlush(workspace);

        deliver(workspace, event);

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId)
                .containsExactlyInAnyOrderElementsOf(required(event.repositoriesAdded()).stream()
                        .map(GitHubRepositoryRefDTO::id)
                        .toList());
        assertThat(workspaceRepository
                        .findById(required(workspace.getId()))
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldKeepTheMonitorsOfTheConnectedInstallationWhenARemovalOfTheEarlierOneArrivesLate() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.removed");
        long earlier = required(event.installation()).id();
        Workspace workspace = setupTestWorkspace(earlier + 1, "HephaestusTest");
        Connection ended =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(earlier, null));
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        long endedId = required(connectionRepository.save(ended).getId());
        List<Long> monitored = monitorRemovedRepositories(workspace, event);

        handleOn(workspace.getId(), endedId, handler, event);

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId)
                .containsExactlyInAnyOrderElementsOf(monitored);
    }

    /** Another workspace's removal of the repository holds the removal lock, and may need any row of the mirror. */
    @Test
    void shouldNotHoldAnAddedRepositoryWhileARemovedOneWaitsForAnotherRemoval() throws Exception {
        var installation =
                required(loadPayload("installation_repositories.added").installation());
        Workspace workspace = setupTestWorkspace(installation.id(), "HephaestusTest");
        Repository added = mirrored("added", 910_001L);
        Repository removed = mirrored("removed", 910_002L);
        monitorRepository.save(
                connectedRepository(workspace, removed.getNameWithOwner(), required(removed.getNativeId())));
        var event = new GitHubInstallationRepositoriesEventDTO(
                "added", installation, List.of(reference(added)), List.of(reference(removed)), null);
        long addedId = required(added.getId());
        long removedId = required(removed.getId());

        try (var executor = Executors.newSingleThreadExecutor()) {
            var removal = HeldTransaction.holdIn(
                    transactions, jdbc, () -> unusedRepositories.lockForRemoval(List.of(removedId)));
            var delivery =
                    CompletableFuture.runAsync(OrganizationJobs.capture(() -> deliver(workspace, event)), executor);
            removal.commitAfter(delivery, () -> {
                assertThat(delivery).isNotDone();
                assertThat(fixtureRows.queryForObject(
                                "SELECT id FROM github.repository WHERE id = ? FOR UPDATE NOWAIT", Long.class, addedId))
                        .isEqualTo(addedId);
            });
            delivery.get(20, TimeUnit.SECONDS);
        }

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getNativeId)
                .containsExactly(added.getNativeId());
        assertThat(repositoryRepository.findById(removedId)).isEmpty();
    }

    @Test
    void shouldHandleNullInstallationGracefully() {
        // Given - event with null installation
        GitHubInstallationRepositoriesEventDTO event =
                new GitHubInstallationRepositoriesEventDTO("added", null, null, null, null);

        // When - should not throw
        handle(handler, event);
        // Then - handler logs warning but doesn't crash
    }

    @Test
    void shouldHandleNullRepositoryListsGracefully() throws Exception {
        // Given - load a valid event and create with null lists
        GitHubInstallationRepositoriesEventDTO baseEvent = loadPayload("installation_repositories.added");
        GitHubInstallationRepositoriesEventDTO event = new GitHubInstallationRepositoriesEventDTO(
                "added",
                baseEvent.installation(),
                null, // repositoriesAdded null
                null, // repositoriesRemoved null
                baseEvent.sender());
        Workspace workspace =
                setupTestWorkspace(required(baseEvent.installation()).id(), "HephaestusTest");

        // When - should not throw
        deliver(workspace, event);
        // Then - handler handles null lists gracefully
    }

    /** The event arrives now, on the connection of the workspace, as the inbox stores it. */
    private void deliver(Workspace workspace, GitHubInstallationRepositoriesEventDTO event) {
        long workspaceId = workspace.getId();
        handleOn(workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), handler, event, observations.databaseTime());
    }

    /** The workspace monitors each repository that the event removes. */
    private List<Long> monitorRemovedRepositories(Workspace workspace, GitHubInstallationRepositoriesEventDTO event) {
        return required(event.repositoriesRemoved()).stream()
                .map(repository -> monitorRepository
                        .save(connectedRepository(workspace, repository.fullName(), required(repository.id())))
                        .getNativeId())
                .toList();
    }

    private Repository mirrored(String name, long nativeId) {
        Repository repository = new Repository();
        repository.setServerId(required(gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow()
                .getId()));
        repository.setNativeId(nativeId);
        repository.setName(name);
        repository.setNameWithOwner("HephaestusTest/" + name);
        repository.setHtmlUrl("https://github.com/HephaestusTest/" + name);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        return repositoryRepository.saveAndFlush(repository);
    }

    private static GitHubRepositoryRefDTO reference(Repository repository) {
        return new GitHubRepositoryRefDTO(
                repository.getNativeId(),
                "R_fixture",
                repository.getName(),
                repository.getNameWithOwner(),
                true,
                null,
                null);
    }

    private GitHubInstallationRepositoriesEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubInstallationRepositoriesEventDTO.class);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
