package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.dto.GitHubInstallationTargetEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubInstallationTargetEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubInstallationTargetEventHandler handler;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    private Workspace setupTestWorkspace(GitHubInstallationTargetEventDTO event) {
        long installationId = required(event.installation()).id();
        long accountId = required(required(event.account()).id());
        String login = required(event.changes()).login().from();
        var type = "Organization".equals(event.targetType()) ? AccountType.ORG : AccountType.USER;
        var workspace = WorkspaceTestFixtures.installationWorkspace(installationId, login)
                .withSlug(login.toLowerCase(Locale.ROOT))
                .withAccountType(type)
                .build();
        var saved = workspaceRepository.saveAndFlush(workspace);
        var connection =
                new Connection(saved.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
        connection.setDisplayName(login);
        ConnectionFixtures.confirmRoot(connection, new Connection.Root(accountId, type, login, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connectionRepository.saveAndFlush(connection);
        var provider = IdentityProviderFixtures.gitHub(gitProviderRepository);
        if (type == AccountType.ORG)
            linkOrganization(saved, accountId, login, Objects.requireNonNull(provider.getId()));
        return saved;
    }

    private void linkOrganization(Workspace workspace, long accountId, String login, long serverId) {
        Organization org = new Organization();
        org.setNativeId(accountId);
        org.setLogin(login);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/" + accountId + "?v=4");
        org.setHtmlUrl("https://github.com/" + login);
        org.setServerId(serverId);
        WorkspaceTestFixtures.linkOrganization(
                workspace, organizationRepository.saveAndFlush(org).getId());
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("installation.installation_target");
    }

    @Test
    void shouldHandleRenamedEvent() throws Exception {
        // Given - use installation_target.json which has action: "renamed"
        GitHubInstallationTargetEventDTO event = loadPayload("installation_target");
        var workspace = setupTestWorkspace(event);

        handleOn(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), handler, event);

        assertThat(event.action()).isEqualTo("renamed");
        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getAccountLogin())
                .isEqualTo("HephaestusTest2");
    }

    @Test
    void shouldRenameTheAccountAlsoWhileTheWorkspaceIsSuspended() throws Exception {
        GitHubInstallationTargetEventDTO event = loadPayload("installation_target");
        Workspace workspace = setupTestWorkspace(event);
        workspace.suspend();
        workspace = workspaceRepository.saveAndFlush(workspace);
        var monitor = monitors.saveAndFlush(connectedRepository(workspace, "HephaestusTest/demo", 41L));

        handleOn(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), handler, event);

        Workspace renamed =
                workspaceRepository.findById(required(workspace.getId())).orElseThrow();
        assertThat(renamed.getAccountLogin()).isEqualTo("HephaestusTest2");
        assertThat(renamed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(monitors.findById(monitor.getId()).orElseThrow().getNameWithOwner())
                .isEqualTo("HephaestusTest2/demo");
    }

    @Test
    void shouldHandleRenamedEventForUser() throws Exception {
        // Given - use installation_target_user.json for user account rename
        GitHubInstallationTargetEventDTO event = loadPayload("installation_target_user");
        var workspace = setupTestWorkspace(event);

        handleOn(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), handler, event);

        assertThat(event.action()).isEqualTo("renamed");
        assertThat(event.targetType()).isEqualTo("User");
        var source = connectionRepository.findByWorkspaceId(workspace.getId()).getFirst();
        assertThat(required(source.getRoot()).path()).isEqualTo("SoloMaintainerNew");
    }

    @Test
    void shouldHandleNullAccountGracefully() {
        // Given - event with null account
        GitHubInstallationTargetEventDTO event = new GitHubInstallationTargetEventDTO(
                "renamed",
                null, // installation
                null, // account
                "Organization",
                null, // changes
                null // sender
                );

        // When - should not throw
        handle(handler, event);
        // Then - handler logs warning but doesn't crash
    }

    @ParameterizedTest
    @CsvSource({"ReNaMeD,HephaestusTest2", "unknown_action,HephaestusTest", ",HephaestusTest"})
    void shouldRenameOnlyForTheRenameAction(@Nullable String action, String expectedLogin) throws Exception {
        ObjectNode payload = objectMapper.valueToTree(loadPayload("installation_target"));
        if (action == null) payload.remove("action");
        else payload.put("action", action);
        var event = objectMapper.treeToValue(payload, GitHubInstallationTargetEventDTO.class);
        var workspace = setupTestWorkspace(event);

        handleOn(workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), handler, event);

        assertThat(workspaceRepository
                        .findById(required(workspace.getId()))
                        .orElseThrow()
                        .getAccountLogin())
                .isEqualTo(expectedLogin);
    }

    private GitHubInstallationTargetEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubInstallationTargetEventDTO.class);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
