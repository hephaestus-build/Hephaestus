package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.Assertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class GitHubInstallationEventHandlerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private GitHubInstallationEventHandler handler;

    @Mock
    private GitHubAppTokenService appTokens;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ActiveConnections sources;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @BeforeEach
    void setUp() {
        // A local provider boundary keeps the shared Spring context and all transactional
        // provisioning collaborators real, without requiring an App private key or network.
        handler = new GitHubInstallationEventHandler(binding, appTokens);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("installation.installation");
    }

    @Test
    void shouldCloseExistingWorkspaceWhenDeleted() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.deleted");
        Workspace workspace = createWorkspaceFor(event);

        handleOn(workspaceId, connectionId, handler, event);

        assertThat(workspaceRepository.findById(Objects.requireNonNull(workspace.getId())))
                .hasValueSatisfying(persisted -> {
                    assertThat(persisted.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
                    assertThat(persisted.getClosingAt()).isNotNull();
                });
    }

    @Test
    void shouldSuspendOnlyTheConnectionWhenProviderConfirmsSuspension() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.suspend");
        createWorkspaceFor(event);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(true);

        handleOn(workspaceId, connectionId, handler, event);

        assertThat(persistedWorkspace().getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(providerSuspends()).isTrue();
    }

    @Test
    void shouldEndTheSuspensionWhenProviderConfirmsActivation() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.unsuspend");
        createWorkspaceFor(event);
        binding.reportSuspension(workspaceId, connectionId, installationId(event), true);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);

        handleOn(workspaceId, connectionId, handler, event);

        assertThat(providerSuspends()).isFalse();
    }

    @Test
    void shouldKeepAnAdminsPauseWhenGitHubEndsItsOwnPause() throws IOException {
        var event = loadPayload("installation.unsuspend");
        Workspace workspace = createWorkspaceFor(event);
        binding.reportSuspension(workspaceId, connectionId, installationId(event), true);
        workspace.suspend();
        workspaceRepository.saveAndFlush(workspace);

        handleOn(workspaceId, connectionId, handler, event);

        Workspace paused = persistedWorkspace();
        assertThat(paused.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(paused.getSuspendedByAdminAt()).isNotNull();
        assertThat(providerSuspends()).isFalse();
        assertThat(paused.resume()).isTrue();
        assertThat(paused.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldEndTheSuspensionWhenSuspendEventIsStale() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.suspend");
        createWorkspaceFor(event);
        binding.reportSuspension(workspaceId, connectionId, installationId(event), true);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);

        handleOn(workspaceId, connectionId, handler, event);

        assertThat(providerSuspends()).isFalse();
    }

    @Test
    void shouldSuspendTheConnectionWhenUnsuspendEventIsStale() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.unsuspend");
        createWorkspaceFor(event);
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(true);

        handleOn(workspaceId, connectionId, handler, event);

        assertThat(persistedWorkspace().getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(providerSuspends()).isTrue();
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

        handleOn(workspaceId, connectionId, handler, event);

        assertThat(readInTransaction.get()).isFalse();
        assertThat(providerSuspends()).isTrue();
    }

    @Test
    void shouldPreserveStatusForRetryWhenProviderVerificationFails() throws IOException {
        GitHubInstallationEventDTO event = loadPayload("installation.suspend");
        createWorkspaceFor(event);
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new UncheckedIOException(new IOException("fixture provider unavailable")));

        Assertions.assertThatThrownBy(() -> handleOn(workspaceId, connectionId, handler, event))
                .isInstanceOf(UncheckedIOException.class);

        assertThat(persistedWorkspace().getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    void shouldKeepTheSuspensionWhenTheCreatedEventCannotVerifyStatus() throws IOException {
        var event = loadPayload("installation.created");
        createWorkspaceFor(event);
        binding.reportSuspension(workspaceId, connectionId, installationId(event), true);
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new UncheckedIOException(new IOException("fixture provider unavailable")));

        Assertions.assertThatThrownBy(() -> handleOn(workspaceId, connectionId, handler, event))
                .isInstanceOf(UncheckedIOException.class);

        assertThat(providerSuspends()).isTrue();
    }

    @Test
    void shouldFailTheEventWhenTheStatusReadFailsForAnotherReasonThanTheRequest() throws IOException {
        var event = loadPayload("installation.created");
        createWorkspaceFor(event);
        when(appTokens.isInstallationSuspended(installationId(event)))
                .thenThrow(new IllegalStateException("fixture defect"));

        assertThatIllegalStateException().isThrownBy(() -> handleOn(workspaceId, connectionId, handler, event));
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

        assertThat(persistedWorkspace().getId()).isEqualTo(workspace.getId());
        assertThat(persistedWorkspace().getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(output).contains("Received installation event with missing data: action=created");
    }

    private long workspaceId;
    private long connectionId;

    private Workspace createWorkspaceFor(GitHubInstallationEventDTO event) {
        long id = installationId(event);
        Workspace workspace = workspaceWithInstallation(id, id, "proof-" + id, GitHubAccountType.ORGANIZATION, null);
        workspaceId = workspace.getId();
        connectionId = WorkspaceTestFixtures.sourceId(workspaceId);
        return workspace;
    }

    private Workspace persistedWorkspace() {
        return workspaceRepository.findById(workspaceId).orElseThrow();
    }

    private boolean providerSuspends() {
        return sources.findActive(persistedWorkspace().getId())
                .filter(ActiveConnection::paused)
                .isPresent();
    }

    private static long installationId(GitHubInstallationEventDTO event) {
        return Objects.requireNonNull(event.installation()).id();
    }

    private GitHubInstallationEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubInstallationEventDTO.class);
    }
}
