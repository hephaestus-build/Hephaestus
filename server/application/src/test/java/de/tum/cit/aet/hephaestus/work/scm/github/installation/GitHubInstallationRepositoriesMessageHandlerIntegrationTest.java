package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationRepositoriesEventDTO;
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
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;

class GitHubInstallationRepositoriesMessageHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubInstallationRepositoriesMessageHandler handler;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private RepositoryToMonitorRepository monitorRepository;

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
        org.setProviderId(Objects.requireNonNull(gitProvider.getId()));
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
        saved.setPublicActivityEnabled(true);
        saved.setOrganizationId(org.getId());
        return workspaceRepository.save(saved);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.key().eventType()).isEqualTo("installation.installation_repositories");
    }

    @Test
    void shouldHandleAddedEvent() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.added");
        setupTestWorkspace(required(event.installation()).id(), "HephaestusTest");

        handler.handleEvent(event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("added");
    }

    @Test
    void shouldStopMonitoringTheRepositoriesThatGitHubRemovedFromTheConnectedInstallation() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.removed");
        Workspace workspace = setupTestWorkspace(required(event.installation()).id(), "HephaestusTest");
        monitorRemovedRepositories(workspace, event);

        handler.handleEvent(event);

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    @Test
    void shouldKeepTheMonitorsOfTheConnectedInstallationWhenARemovalOfTheEarlierOneArrivesLate() throws Exception {
        GitHubInstallationRepositoriesEventDTO event = loadPayload("installation_repositories.removed");
        long earlier = required(event.installation()).id();
        Workspace workspace = setupTestWorkspace(earlier + 1, "HephaestusTest");
        Connection ended = new Connection(
                workspace.getId(),
                IntegrationKind.GITHUB,
                Long.toString(earlier),
                new ConnectionConfig.GitHubAppConfig(earlier, "HephaestusTest", null, Set.of()));
        ConnectionFixtures.reachState(ended, IntegrationState.UNINSTALLED);
        connectionRepository.save(ended);
        List<Long> monitored = monitorRemovedRepositories(workspace, event);

        handler.handleEvent(event);

        assertThat(monitorRepository.findByWorkspaceId(workspace.getId()))
                .extracting(RepositoryToMonitor::getNativeId)
                .containsExactlyInAnyOrderElementsOf(monitored);
    }

    @Test
    void shouldHandleNullInstallationGracefully() {
        // Given - event with null installation
        GitHubInstallationRepositoriesEventDTO event =
                new GitHubInstallationRepositoriesEventDTO("added", null, null, null, null);

        // When - should not throw
        handler.handleEvent(event);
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
        setupTestWorkspace(required(baseEvent.installation()).id(), "HephaestusTest");

        // When - should not throw
        handler.handleEvent(event);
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

    private GitHubInstallationRepositoriesEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubInstallationRepositoriesEventDTO.class);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
