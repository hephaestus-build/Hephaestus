package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationTargetEventDTO;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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
    private RepositoryToMonitorRepository monitors;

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
        WorkspaceTestFixtures.linkOrganization(saved, org.getId());
        return workspaceRepository.save(saved);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("installation.installation_target");
    }

    @Test
    void shouldHandleRenamedEvent() throws Exception {
        // Given - use installation_target.json which has action: "renamed"
        GitHubInstallationTargetEventDTO event = loadPayload("installation_target");
        setupTestWorkspace(required(event.installation()).id(), "OldName");

        handle(handler, event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("renamed");
    }

    /** The event has no workspace, so the inbox does not keep it for the resume. */
    @Test
    void shouldRenameTheAccountAlsoWhileTheWorkspaceIsSuspended() throws Exception {
        GitHubInstallationTargetEventDTO event = loadPayload("installation_target");
        Workspace workspace = setupTestWorkspace(required(event.installation()).id(), "HephaestusTest");
        workspace.suspend();
        workspace = workspaceRepository.saveAndFlush(workspace);
        var monitor =
                monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, "HephaestusTest/demo", 41L));

        handle(handler, event);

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
        setupTestWorkspace(required(event.installation()).id(), "SoloMaintainer");

        handle(handler, event);

        // Then - handler processes without error
        assertThat(event.action()).isEqualTo("renamed");
        assertThat(event.targetType()).isEqualTo("User");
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
        var workspace = setupTestWorkspace(required(event.installation()).id(), "HephaestusTest");

        handle(handler, event);

        assertThat(workspaceRepository
                        .findById(required(workspace.getId()))
                        .orElseThrow()
                        .getAccountLogin())
                .isEqualTo(expectedLogin);
    }

    private GitHubInstallationTargetEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubInstallationTargetEventDTO.class);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
