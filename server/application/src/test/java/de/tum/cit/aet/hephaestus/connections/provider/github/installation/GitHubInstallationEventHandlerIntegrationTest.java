package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationEventDTO.GitHubInstallationDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
@ResourceLock(Resources.SYSTEM_OUT)
@ResourceLock(
        value = "github.connect.attempts",
        mode = ResourceAccessMode.READ) // An open one holds every installation back.
class GitHubInstallationEventHandlerIntegrationTest extends BaseIntegrationTest {
    private final long installationId = Unique.id();
    private final long accountId = Unique.id();
    private final String login = Unique.name("HephaestusTest");

    private GitHubInstallationEventHandler handler;

    @Mock
    private GitHubAppTokenService appTokens;

    @Autowired
    private WorkspaceSetup workspaceSetup;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private GitHubInstallations installations;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private InstallationConnections installationConnections;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @BeforeEach
    void setUp() {
        // An attempt that an earlier test left open would hold a new installation back.
        jdbc.update("DELETE FROM oauth_state_nonce WHERE kind = 'GITHUB'");
        IdentityProviderFixtures.gitHub(gitProviderRepository);
        // A local provider boundary keeps the shared Spring context and all transactional
        // provisioning collaborators real, without requiring an App private key or network.
        handler = new GitHubInstallationEventHandler(binding, workspaceSetup, appTokens);
    }

    @Test
    void shouldPersistActiveWorkspaceWhenCreated(CapturedOutput output) throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.created");
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);

        handle(handler, event);

        Workspace workspace = persistedWorkspace(event);
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(workspace.getAccountLogin()).isEqualTo(login);
        assertThat(workspace.getRepositorySelection()).isEqualTo(RepositorySelection.ALL);
        assertThat(output).doesNotContain("skipping status update: installationId=" + installationId);
    }

    @Test
    void shouldCloseExistingWorkspaceWhenDeleted() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.deleted");
        Workspace workspace = createWorkspaceFor(event);

        handle(handler, event);

        assertThat(workspaceRepository.findById(Objects.requireNonNull(workspace.getId())))
                .hasValueSatisfying(persisted -> {
                    assertThat(persisted.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
                    assertThat(persisted.getClosingAt()).isNotNull();
                });
    }

    @Test
    void shouldReopenTheClosedWorkspaceWhenTheOrganizationInstallsTheAppAgain() throws IOException {
        GitHubInstallationEventDTO deleted = loadPayload("installation.deleted");
        Workspace workspace = createWorkspaceFor(deleted);
        handle(handler, deleted);
        var old = Objects.requireNonNull(deleted.installation());
        var reinstalled = new GitHubInstallationDTO(
                Unique.id(), old.appId(), old.targetType(), "all", old.permissions(), old.events(), old.account());
        when(appTokens.isInstallationSuspended(reinstalled.id())).thenReturn(false);

        handle(handler, new GitHubInstallationEventDTO("created", reinstalled, List.of()));

        assertThat(installationConnections.findWorkspaceId(reinstalled.id()).flatMap(workspaceRepository::findById))
                .hasValueSatisfying(persisted -> {
                    assertThat(persisted.getId()).isEqualTo(workspace.getId());
                    assertThat(persisted.getClosingAt()).isNull();
                    assertThat(persisted.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
                });
    }

    @Test
    void shouldKeepTheClosedWorkspaceUnboundWhenALateEventOfTheUninstalledInstallationArrives() throws IOException {
        GitHubInstallationEventDTO deleted = loadPayload("installation.deleted");
        Workspace workspace = createWorkspaceFor(deleted);
        handle(handler, deleted);
        when(appTokens.isInstallationSuspended(installationId(deleted)))
                .thenThrow(new InstallationNotFoundException(installationId(deleted)));

        handle(handler, new GitHubInstallationEventDTO("new_permissions_accepted", deleted.installation(), List.of()));

        long workspaceId = Objects.requireNonNull(workspace.getId());
        assertThat(workspaceRepository.findById(workspaceId))
                .hasValueSatisfying(
                        persisted -> assertThat(persisted.getClosingAt()).isNotNull());
        assertThat(connectionRepository.findByWorkspaceId(workspaceId))
                .as("the uninstalled installation stays unbound")
                .extracting(Connection::getState)
                .doesNotContain(ConnectionState.ACTIVE);
    }

    @Test
    void shouldSuspendExistingWorkspaceWhenProviderConfirmsSuspension() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.suspend");
        createWorkspaceFor(event);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(true);

        handle(handler, event);

        assertThat(persistedWorkspace(event).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldCreateNoWorkspaceWhileGitHubSuspendsTheNewInstallation() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.created");
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(true);

        handle(handler, event);

        assertThat(installationConnections.findWorkspaceId(installationId(event)))
                .isEmpty();
    }

    @Test
    void shouldReactivateSuspendedWorkspaceWhenProviderConfirmsActivation() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.unsuspend");
        Workspace workspace = createWorkspaceFor(event);
        workspace.suspendByProvider();
        workspaceRepository.saveAndFlush(workspace);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);

        handle(handler, event);

        assertThat(persistedWorkspace(event).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldKeepAnAdminsPauseWhenGitHubEndsItsOwnPause() throws IOException {
        var event = loadPayload("installation.unsuspend");
        Workspace workspace = createWorkspaceFor(event);
        workspace.suspendByProvider();
        workspace.suspend();
        workspaceRepository.saveAndFlush(workspace);

        handle(handler, event);

        Workspace paused = persistedWorkspace(event);
        assertThat(paused.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(paused.getSuspendedByAdminAt()).isNotNull();
        assertThat(paused.getSuspendedByProviderAt()).isNull();
        assertThat(paused.resume()).isTrue();
        assertThat(paused.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldTakeANewRepositorySelectionWhileAnAdminPausesTheWorkspace() throws IOException {
        var event = loadPayload("installation.created");
        Workspace workspace = createWorkspaceFor(event);
        workspace.setRepositorySelection(RepositorySelection.SELECTED);
        workspace.suspend();
        workspaceRepository.saveAndFlush(workspace);

        handle(handler, new GitHubInstallationEventDTO("new_permissions_accepted", event.installation(), List.of()));

        Workspace paused = persistedWorkspace(event);
        assertThat(paused.getRepositorySelection()).isEqualTo(RepositorySelection.ALL);
        assertThat(paused.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldActivateWorkspaceWhenSuspendEventIsStale() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.suspend");
        Workspace workspace = createWorkspaceFor(event);
        workspace.suspendByProvider();
        workspaceRepository.saveAndFlush(workspace);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);

        handle(handler, event);

        assertThat(persistedWorkspace(event).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldSuspendWorkspaceWhenUnsuspendEventIsStale() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.unsuspend");
        createWorkspaceFor(event);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(true);

        handle(handler, event);

        assertThat(persistedWorkspace(event).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldReadProviderStatusWithoutTransactionWhenSuspensionArrives() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.suspend");
        createWorkspaceFor(event);
        var readInTransaction = new AtomicReference<@Nullable Boolean>();
        when(appTokens.isInstallationSuspended(installationId(event))).thenAnswer(invocation -> {
            readInTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return true;
        });

        handle(handler, event);

        assertThat(readInTransaction.get()).isFalse();
        assertThat(persistedWorkspace(event).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldPreserveStatusAndExplainWhenProviderVerificationFails(CapturedOutput output) throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.suspend");
        createWorkspaceFor(event);
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new UncheckedIOException(new IOException("fixture provider unavailable")));

        handle(handler, event);

        assertThat(persistedWorkspace(event).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        // The failure is named by class; the provider's message is not repeated in the shared log.
        assertThat(output)
                .contains("Failed to verify installation status via API, skipping status update:" + " installationId="
                        + installationId + ", error=UncheckedIOException")
                .doesNotContain("fixture provider unavailable");
    }

    @Test
    void shouldKeepTheProviderPauseWhenTheCreatedEventCannotVerifyStatus(CapturedOutput output) throws IOException {
        var event = loadPayload("installation.created");
        var workspace = createWorkspaceFor(event);
        workspace.suspendByProvider();
        workspaceRepository.saveAndFlush(workspace);
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new UncheckedIOException(new IOException("fixture provider unavailable")));

        handle(handler, event);

        var paused = persistedWorkspace(event);
        assertThat(paused.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(paused.getSuspendedByProviderAt()).isNotNull();
        assertThat(output)
                .contains("skipping status update: installationId=" + installationId)
                .doesNotContain("fixture provider unavailable");
    }

    @Test
    void shouldFailTheEventWhenTheStatusReadFailsForAnotherReasonThanTheRequest() throws IOException {
        var event = loadPayload("installation.created");
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new IllegalStateException("fixture defect"));

        assertThatIllegalStateException().isThrownBy(() -> handle(handler, event));

        assertThat(installationConnections.findWorkspaceId(installationId(event)))
                .isEmpty();
    }

    @Test
    void shouldNotProvisionWorkspaceWhenCreatedInstallationNoLongerExists() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.created");
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new InstallationNotFoundException(installationId(event)));

        handle(handler, event);

        assertThat(installationConnections.findWorkspaceId(installationId(event)))
                .isEmpty();
    }

    @Test
    void shouldStoreTheOrganizationWhenItsDeclinedInstallationGetsNoWorkspace() throws IOException {
        var event = loadPayload("installation.created");
        var installation = Objects.requireNonNull(event.installation());
        var account = installation.account();
        transactionTemplate.executeWithoutResult(status -> installations.recordPending(
                installation.id(), account.id(), account.login(), WorkspaceSetup.AccountType.ORGANIZATION));
        jdbc.update(
                "UPDATE github_installation SET status = 'DECLINED', decided_at = now() WHERE installation_id = ?",
                installation.id());

        handle(handler, event);

        assertThat(installationConnections.findWorkspaceId(installation.id())).isEmpty();
        long providerId = Objects.requireNonNull(gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow()
                .getId());
        assertThat(organizationService.findId(account.id(), providerId)).isPresent();
    }

    @Test
    void shouldExplainAnInstallationWithoutAnId(CapturedOutput output) {
        handle(handler, objectMapper.readValue("""
                {"action": "created", "installation": {}}""", GitHubInstallationEventDTO.class));

        assertThat(output).contains("Received installation event with missing data: action=created");
    }

    @Test
    void shouldExplainMissingInstallationWithoutChangingExistingWorkspace(CapturedOutput output) throws IOException {
        GitHubInstallationEventDTO existing = loadPayload("installation.created");
        Workspace workspace = createWorkspaceFor(existing);

        handle(handler, new GitHubInstallationEventDTO("created", null, null));

        assertThat(persistedWorkspace(existing).getId()).isEqualTo(workspace.getId());
        assertThat(persistedWorkspace(existing).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(output).contains("Received installation event with missing data: action=created");
    }

    private Workspace createWorkspaceFor(GitHubInstallationEventDTO event) {
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);
        handle(handler, new GitHubInstallationEventDTO("created", event.installation(), event.repositories()));
        return persistedWorkspace(event);
    }

    private Workspace persistedWorkspace(GitHubInstallationEventDTO event) {
        return installationConnections
                .findWorkspaceId(installationId(event))
                .flatMap(workspaceRepository::findById)
                .orElseThrow();
    }

    private static long installationId(GitHubInstallationEventDTO event) {
        return Objects.requireNonNull(event.installation()).id();
    }

    /** The payload that GitHub sent, about an installation and an organization of this test. */
    private GitHubInstallationEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8)
                .replaceAll("78180416|78181208", Long.toString(installationId))
                .replace("215361191", Long.toString(accountId))
                .replace("HephaestusTest", login);
        return objectMapper.readValue(json, GitHubInstallationEventDTO.class);
    }
}
