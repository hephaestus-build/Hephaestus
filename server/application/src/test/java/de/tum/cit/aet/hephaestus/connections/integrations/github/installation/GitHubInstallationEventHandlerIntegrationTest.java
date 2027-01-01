package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationEventDTO.GitHubInstallationDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.organization.OrganizationService;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class GitHubInstallationEventHandlerIntegrationTest extends BaseIntegrationTest {
    private GitHubInstallationEventHandler handler;

    @Mock
    private GitHubAppTokenService appTokens;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private GitHubInstallations installations;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private RecordedConnections recordedConnections;

    @Autowired
    private ActiveConnections sources;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        if (gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty()) {
            gitProviderRepository.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        }
        // A local provider boundary keeps the shared Spring context and all transactional
        // provisioning collaborators real, without requiring an App private key or network.
        handler = new GitHubInstallationEventHandler(binding, appTokens);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("installation.installation");
    }

    @Test
    void shouldPersistActiveWorkspaceWhenCreated(CapturedOutput output) throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.created");
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);

        handle(handler, event);

        Workspace workspace = persistedWorkspace(event);
        assertThat(workspace.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(workspace.getAccountLogin()).isEqualTo("HephaestusTest");
        assertThat(output)
                .doesNotContain("Could not verify installation status", "GitHub App credentials not configured");
    }

    @ParameterizedTest
    @ValueSource(strings = {"all", "selected"})
    void shouldFollowExactlyTheRepositoriesOfTheInstallationAndStoreNoChoice(String reported) {
        var event = objectMapper.readValue("""
                {"action": "created",
                 "installation": {"id": 5101, "app_id": 1, "target_type": "Organization", "repository_selection": "%s",
                                  "account": {"id": 5102, "login": "choice", "type": "Organization"}},
                 "repositories": [{"id": 5103, "name": "one", "full_name": "choice/one", "private": true},
                                  {"id": 5104, "name": "two", "full_name": "choice/two", "private": false}]}
                """.formatted(reported), GitHubInstallationEventDTO.class);
        when(appTokens.isInstallationSuspended(5101L)).thenReturn(false);

        handle(handler, event);

        Workspace workspace = persistedWorkspace(event);
        assertThat(jdbc.queryForList(
                        "SELECT name_with_owner FROM github.connected_repository WHERE workspace_id = ?",
                        String.class,
                        workspace.getId()))
                .containsExactlyInAnyOrder("choice/one", "choice/two");
        assertThat(WorkspaceTestFixtures.selectionOf(workspace.getId())).isNull();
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
                old.id() + 1, old.appId(), old.targetType(), old.permissions(), old.events(), old.account(), null);
        when(appTokens.isInstallationSuspended(reinstalled.id())).thenReturn(false);

        handle(handler, new GitHubInstallationEventDTO("created", reinstalled, List.of()));

        assertThat(recordedConnections
                        .findInstallationWorkspaceId(reinstalled.id())
                        .flatMap(workspaceRepository::findById))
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
    void shouldSuspendOnlyTheConnectionWhenProviderConfirmsSuspension() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.suspend");
        createWorkspaceFor(event);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(true);

        handle(handler, event);

        assertThat(persistedWorkspace(event).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(providerSuspends(event)).isTrue();
    }

    @Test
    void shouldCreateNoWorkspaceWhileGitHubSuspendsTheNewInstallation() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.created");
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(true);

        handle(handler, event);

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId(event)))
                .isEmpty();
    }

    @Test
    void shouldEndTheSuspensionWhenProviderConfirmsActivation() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.unsuspend");
        createWorkspaceFor(event);
        binding.reportSuspension(installationId(event), true);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);

        handle(handler, event);

        assertThat(providerSuspends(event)).isFalse();
    }

    @Test
    void shouldKeepAnAdminsPauseWhenGitHubEndsItsOwnPause() throws IOException {
        var event = loadPayload("installation.unsuspend");
        Workspace workspace = createWorkspaceFor(event);
        binding.reportSuspension(installationId(event), true);
        workspace.suspend();
        workspaceRepository.saveAndFlush(workspace);

        handle(handler, event);

        Workspace paused = persistedWorkspace(event);
        assertThat(paused.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(paused.getSuspendedByAdminAt()).isNotNull();
        assertThat(providerSuspends(event)).isFalse();
        assertThat(paused.resume()).isTrue();
        assertThat(paused.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldEndTheSuspensionWhenSuspendEventIsStale() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.suspend");
        createWorkspaceFor(event);
        binding.reportSuspension(installationId(event), true);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);

        handle(handler, event);

        assertThat(providerSuspends(event)).isFalse();
    }

    @Test
    void shouldSuspendTheConnectionWhenUnsuspendEventIsStale() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.unsuspend");
        createWorkspaceFor(event);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(true);

        handle(handler, event);

        assertThat(persistedWorkspace(event).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(providerSuspends(event)).isTrue();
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
        assertThat(providerSuspends(event)).isTrue();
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
                .contains("Failed to verify installation status via API, skipping status update:"
                        + " installationId=78181208, error=UncheckedIOException")
                .doesNotContain("fixture provider unavailable");
    }

    @Test
    void shouldKeepTheSuspensionWhenTheCreatedEventCannotVerifyStatus(CapturedOutput output) throws IOException {
        var event = loadPayload("installation.created");
        createWorkspaceFor(event);
        binding.reportSuspension(installationId(event), true);
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new UncheckedIOException(new IOException("fixture provider unavailable")));

        handle(handler, event);

        assertThat(providerSuspends(event)).isTrue();
        assertThat(output).contains("skipping status update").doesNotContain("fixture provider unavailable");
    }

    @Test
    void shouldFailTheEventWhenTheStatusReadFailsForAnotherReasonThanTheRequest() throws IOException {
        var event = loadPayload("installation.created");
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new IllegalStateException("fixture defect"));

        assertThatIllegalStateException().isThrownBy(() -> handle(handler, event));

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId(event)))
                .isEmpty();
    }

    @Test
    void shouldNotProvisionWorkspaceWhenCreatedInstallationNoLongerExists() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.created");
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new InstallationNotFoundException(installationId(event)));

        handle(handler, event);

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId(event)))
                .isEmpty();
    }

    @Test
    void shouldStoreTheOrganizationWhenItsDeclinedInstallationGetsNoWorkspace() throws IOException {
        var event = loadPayload("installation.created");
        var installation = Objects.requireNonNull(event.installation());
        var account = installation.account();
        transactionTemplate.executeWithoutResult(status -> installations.recordPending(
                installation.id(), account.id(), account.login(), GitHubAccountType.ORGANIZATION));
        jdbc.update(
                "UPDATE github.installation SET status = 'DECLINED', decided_at = now() WHERE installation_id = ?",
                installation.id());

        handle(handler, event);

        assertThat(recordedConnections.findInstallationWorkspaceId(installation.id()))
                .isEmpty();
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
        return recordedConnections
                .findInstallationWorkspaceId(installationId(event))
                .flatMap(workspaceRepository::findById)
                .orElseThrow();
    }

    private boolean providerSuspends(GitHubInstallationEventDTO event) {
        return sources.providerSuspended(persistedWorkspace(event).getId());
    }

    private static long installationId(GitHubInstallationEventDTO event) {
        return Objects.requireNonNull(event.installation()).id();
    }

    private GitHubInstallationEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubInstallationEventDTO.class);
    }
}
