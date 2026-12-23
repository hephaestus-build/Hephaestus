package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionTokenReplacement.TokenSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ReplacementCredentialCheck;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceAdmins;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatcher;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class ConnectionTokenReplacementTest extends BaseUnitTest {

    private static final BearerToken NEW_TOKEN = new BearerToken("ghp-new", null);
    private static final WorkspaceConnectionRef GITHUB =
            new WorkspaceConnectionRef(IntegrationKind.GITHUB, 7L, null, 11L);
    private static final ConnectionConfig PAT = new GitHubPatConfig(null);

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ReplaceToken replaceToken;

    @Mock
    private ReplacementCredentialCheck providerCheck;

    @Mock
    private WorkspaceLocks workspaces;

    @Mock
    private WorkspaceAdmins admins;

    @Mock
    private ConfigAuditPort configAudit;

    @Mock
    private PlatformTransactionManager transactionManager;

    private static final ArgumentMatcher<Cause> ENTERED_BY_THE_ADMIN =
            cause -> "ADMIN".equals(cause.actorKind()) && Objects.equals(cause.actorAccountId(), 42L);

    private ConnectionTokenReplacement tokens;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        tokens = new ConnectionTokenReplacement(
                connections,
                replaceToken,
                List.of(providerCheck),
                workspaces,
                admins,
                configAudit,
                Clock.fixed(Instant.parse("2026-09-05T08:00:00Z"), ZoneOffset.UTC),
                transactionManager);
    }

    /** The connection with ID 11 in workspace 7. */
    private Connection stored(IntegrationKind kind, ConnectionConfig config, ConnectionState state) {
        Connection connection = new Connection(7L, kind, config);
        ReflectionTestUtils.setField(connection, "id", 11L);
        ReflectionTestUtils.setField(connection, "state", state);
        when(connections.findByIdAndWorkspaceId(11L, 7L)).thenReturn(Optional.of(connection));
        return connection;
    }

    /** The active GitHub connection. */
    private Connection connected() {
        var connection = stored(IntegrationKind.GITHUB, PAT, ConnectionState.ACTIVE);
        when(providerCheck.kind()).thenReturn(IntegrationKind.GITHUB);
        return connection;
    }

    private void verifyNothingStored() {
        verify(replaceToken, never()).replace(anyLong(), any(), any(), any());
        verifyNoInteractions(configAudit);
    }

    @Test
    void shouldStoreNothingWhenTheProviderRefusesTheReplacement() {
        connected();
        var refused = new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "refused");
        doThrow(refused).when(providerCheck).requireAccess(GITHUB, "https://github.com", null, "ghp-new");

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L)).isSameAs(refused);

        verifyNothingStored();
    }

    /** The check gets what it asks the provider about, and not the stored form of the settings. */
    @Test
    void shouldCheckTheTokenForTheServerAndTheGroupOfTheConnection() {
        stored(
                IntegrationKind.GITLAB,
                new GitLabConfig("https://gitlab.example.com", 42L, null),
                ConnectionState.ACTIVE);
        when(providerCheck.kind()).thenReturn(IntegrationKind.GITLAB);
        var refused = new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "refused");
        doThrow(refused)
                .when(providerCheck)
                .requireAccess(
                        new WorkspaceConnectionRef(IntegrationKind.GITLAB, 7L, "42", 11L),
                        "https://gitlab.example.com",
                        42L,
                        "glpat-new");

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "glpat-new", 42L)).isSameAs(refused);

        verifyNothingStored();
    }

    /** The provider answered for the credential of the first read. Another admin's change since then must win. */
    @Test
    void shouldRefuseTheReplacementWhenTheConnectionChangedDuringTheCheck() {
        var fence = connected().fencingToken();
        when(workspaces.holdActive(7L)).thenReturn(true);
        when(replaceToken.replace(eq(7L), eq(NEW_TOKEN), eq(fence), argThat(ENTERED_BY_THE_ADMIN)))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        conflict -> assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verifyNoInteractions(configAudit);
    }

    /** A suspension changes the workspace and not the connection, so the fence of the credential cannot see it. */
    @Test
    void shouldStoreNothingWhenTheWorkspaceWasSuspendedDuringTheCheck() {
        connected();
        when(workspaces.holdActive(7L)).thenReturn(false);

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L))
                .isInstanceOfSatisfying(ResponseStatusException.class, conflict -> {
                    assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(conflict.getReason()).contains("workspace is no longer active");
                });

        verify(providerCheck).requireAccess(GITHUB, "https://github.com", null, "ghp-new");
        verifyNothingStored();
    }

    @Test
    void shouldNotSendATokenToTheProviderForAConnectionThatTakesNone() {
        stored(IntegrationKind.GITHUB, new GitHubAppConfig(200L, null), ConnectionState.ACTIVE);

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L))
                .isInstanceOf(ConnectionModeConflictException.class);

        verifyNoInteractions(providerCheck);
        verifyNothingStored();
    }

    @ParameterizedTest
    @EnumSource(value = ConnectionState.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void shouldNotSendATokenToTheProviderForAConnectionThatIsNotActive(ConnectionState state) {
        stored(IntegrationKind.GITHUB, PAT, state);

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        conflict -> assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verifyNoInteractions(providerCheck);
        verifyNothingStored();
    }

    /** An instance admin can turn an integration off while a workspace still has its connection. */
    @Test
    void shouldStoreNothingWhenNoCheckOfTheIntegrationRuns() {
        stored(IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.com", null), ConnectionState.ACTIVE);
        when(providerCheck.kind()).thenReturn(IntegrationKind.GITHUB);

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ol-new", 42L))
                .isInstanceOf(ConnectionModeConflictException.class);

        verify(providerCheck, never()).requireAccess(any(), any(), any(), any());
        verifyNothingStored();
    }

    @Test
    void shouldReplaceTheTokenAndRecordItInOneTransactionAfterTheCheck() {
        var connection = connected();
        var fence = connection.fencingToken();
        when(workspaces.holdActive(7L)).thenReturn(true);
        when(replaceToken.replace(eq(7L), eq(NEW_TOKEN), eq(fence), argThat(ENTERED_BY_THE_ADMIN)))
                .thenReturn(Optional.of(new BearerTokenReplacement(connection, true)));

        tokens.replace(7L, 11L, "ghp-new", 42L);

        // The audit says what the write reported, not what an earlier look at the row suggested.
        ArgumentCaptor<ConfigAuditEntry> audited = ArgumentCaptor.forClass(ConfigAuditEntry.class);
        verify(configAudit).record(audited.capture());
        assertThat(audited.getValue().before()).isEqualTo(new TokenSnapshot(11L, true, "GITHUB", null));
        assertThat(audited.getValue().after())
                .isEqualTo(new TokenSnapshot(11L, true, "GITHUB", Instant.parse("2026-09-05T08:00:00Z")));
        // No transaction is open while the provider answers, and the audit commits with the token.
        InOrder order = inOrder(transactionManager, providerCheck, workspaces, admins, replaceToken, configAudit);
        order.verify(transactionManager).commit(any());
        order.verify(providerCheck).requireAccess(GITHUB, "https://github.com", null, "ghp-new");
        order.verify(transactionManager).getTransaction(any());
        order.verify(workspaces).holdActive(7L);
        // The role is asked under the workspace row, which each role change locks first.
        order.verify(admins).require(7L, 42L);
        order.verify(replaceToken).replace(anyLong(), any(), any(), any());
        order.verify(configAudit).record(any());
        order.verify(transactionManager).commit(any());
    }
}
