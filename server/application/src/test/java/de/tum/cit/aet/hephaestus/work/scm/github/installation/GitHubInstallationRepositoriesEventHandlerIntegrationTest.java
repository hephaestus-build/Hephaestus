package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationRepositoriesEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubInstallationRepositoriesEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubInstallationRepositoriesEventHandler handler;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @OwnSpy
    private IdentityProviderLookup identityProviders;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private RepositoryToMonitorRepository monitorRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private UnusedRepositories unusedRepositories;

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    // The events remove monitors, and an item event of a test with the same repository name would fail on their locks.
    private final String login = Unique.name("HephaestusTest");

    private Workspace setupTestWorkspace(Long installationId) {
        // A GitHub server of its own, so the recorded names and ids belong to this test alone.
        IdentityProvider gitProvider = IdentityProviderFixtures.ownGitHub(gitProviderRepository, identityProviders);

        // Create organization
        Organization org = new Organization();
        org.setNativeId(Unique.id());
        org.setLogin(login);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org.setHtmlUrl("https://github.com/" + login);
        org.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        org = organizationRepository.save(org);

        Workspace saved = workspaceRepository.save(WorkspaceTestFixtures.installationWorkspace(installationId, login)
                .withSlug(Unique.slug(login.toLowerCase(Locale.ROOT)))
                .withAccountType(AccountType.ORG)
                .build());
        WorkspaceTestFixtures.connectGitHubApp(connectionRepository, saved, installationId, gitProvider.getServerUrl());
        saved.setPublicActivityEnabled(true);
        saved.setOrganizationId(org.getId());
        return workspaceRepository.save(saved);
    }

    @Test
    void shouldHandleAddedEvent() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.added");
        setupTestWorkspace(required(event.installation()).id());

        handle(handler, event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("added");
    }

    @Test
    void shouldStopMonitoringTheRepositoriesThatGitHubRemovedFromTheConnectedInstallation() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.removed");
        Workspace workspace = setupTestWorkspace(required(event.installation()).id());
        monitorRemovedRepositories(workspace, event);

        handle(handler, event);

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    /** The event has no workspace, so the inbox does not keep it for the resume. */
    @Test
    void shouldStopMonitoringTheRemovedRepositoriesAlsoWhileTheWorkspaceIsSuspended() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.removed");
        Workspace workspace = setupTestWorkspace(required(event.installation()).id());
        monitorRemovedRepositories(workspace, event);
        workspace.suspend();
        workspaceRepository.saveAndFlush(workspace);

        handle(handler, event, observations.databaseTime());

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    @Test
    void shouldMonitorTheAddedRepositoriesAlsoWhileTheWorkspaceIsSuspended() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.added");
        Workspace workspace = setupTestWorkspace(required(event.installation()).id());
        workspace.suspend();
        workspaceRepository.saveAndFlush(workspace);

        handle(handler, event, observations.databaseTime());

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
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
        Workspace workspace = setupTestWorkspace(Unique.id());
        Connection ended =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(earlier, null));
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connectionRepository.save(ended);
        List<Long> monitored = monitorRemovedRepositories(workspace, event);

        handle(handler, event);

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactlyInAnyOrderElementsOf(monitored);
    }

    /** Another workspace's removal of the repository holds the removal lock, and may need any row of the mirror. */
    @Test
    void shouldNotHoldAnAddedRepositoryWhileARemovedOneWaitsForAnotherRemoval() throws Exception {
        var installation =
                required(loadPayload("installation_repositories.added").installation());
        Workspace workspace = setupTestWorkspace(installation.id());
        Repository added = mirrored("added", 910_001L);
        Repository removed = mirrored("removed", 910_002L);
        monitorRepository.save(WorkspaceTestFixtures.repositoryMonitor(
                workspace, removed.getNameWithOwner(), required(removed.getNativeId())));
        var event = new GitHubInstallationRepositoriesEventDTO(
                "added", installation, List.of(reference(added)), List.of(reference(removed)), null);
        long addedId = required(added.getId());
        long removedId = required(removed.getId());

        try (var executor = Executors.newSingleThreadExecutor()) {
            var removal = HeldTransaction.holdIn(
                    transactions, jdbc, () -> unusedRepositories.lockForRemoval(List.of(removedId)));
            var delivery =
                    CompletableFuture.runAsync(() -> handle(handler, event, observations.databaseTime()), executor);
            removal.commitAfter(delivery, () -> {
                assertThat(delivery).isNotDone();
                assertThat(jdbc.queryForObject(
                                "SELECT id FROM repository WHERE id = ? FOR UPDATE NOWAIT", Long.class, addedId))
                        .isEqualTo(addedId);
            });
            delivery.get(20, TimeUnit.SECONDS);
        }

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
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
        setupTestWorkspace(required(baseEvent.installation()).id());

        // When - should not throw
        handle(handler, event);
        // Then - handler handles null lists gracefully
    }

    /** The workspace monitors each repository that the event removes. */
    private List<Long> monitorRemovedRepositories(Workspace workspace, GitHubInstallationRepositoriesEventDTO event) {
        return required(event.repositoriesRemoved()).stream()
                .map(repository -> monitorRepository
                        .save(WorkspaceTestFixtures.repositoryMonitor(
                                workspace, repository.fullName(), required(repository.id())))
                        .getNativeId())
                .toList();
    }

    private Repository mirrored(String name, long nativeId) {
        Repository repository = new Repository();
        repository.setProviderId(identityProviders
                .findId(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow());
        repository.setNativeId(nativeId);
        repository.setName(name);
        repository.setNameWithOwner(login + "/" + name);
        repository.setHtmlUrl("https://github.com/" + login + "/" + name);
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
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        ObjectNode payload = (ObjectNode) objectMapper.readTree(
                resource.getContentAsString(StandardCharsets.UTF_8).replace("HephaestusTest", login));
        // One connection of the server holds an installation.
        payload.withObject("installation").put("id", Unique.id());
        return objectMapper.treeToValue(payload, GitHubInstallationRepositoriesEventDTO.class);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
