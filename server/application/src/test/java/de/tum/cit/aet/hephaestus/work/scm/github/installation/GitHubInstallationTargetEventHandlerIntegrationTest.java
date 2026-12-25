package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationTargetEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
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

    @OwnSpy
    private IdentityProviderLookup identityProviders;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ObjectMapper objectMapper;

    private Workspace setupTestWorkspace(Long installationId, String login) {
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

    @Test
    void shouldHandleUnknownActionGracefully() throws Exception {
        // Given - load a valid event and create with unknown action
        GitHubInstallationTargetEventDTO baseEvent = loadPayload("installation_target");
        GitHubInstallationTargetEventDTO event = new GitHubInstallationTargetEventDTO(
                "unknown_action",
                baseEvent.installation(),
                baseEvent.account(),
                baseEvent.targetType(),
                baseEvent.changes(),
                baseEvent.sender());
        setupTestWorkspace(required(baseEvent.installation()).id(), "OldName");

        // When - should not throw
        handle(handler, event);
        // Then - handler logs debug message for unhandled action
    }

    private GitHubInstallationTargetEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        ObjectNode payload = (ObjectNode) objectMapper.readTree(resource.getContentAsString(StandardCharsets.UTF_8));
        // One connection of the server holds an installation.
        payload.withObject("installation").put("id", Unique.id());
        return objectMapper.treeToValue(payload, GitHubInstallationTargetEventDTO.class);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
