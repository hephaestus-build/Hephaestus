package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.WorkspaceApps;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ExpiredCredentialException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("unit")
class BoundClientsTest {
    private static final IntegrationKind NOTEBOOK =
            new IntegrationKind("NOTEBOOK", IntegrationFamily.DOCUMENTATION, "Notebook");

    private final WorkspaceApps apps = mock();
    private final Connection row = mock();
    private final ConnectionConfig config = mock();
    private final ConnectionRepository rows = mock();
    private final Transport transport = mock();
    private final ProviderTransport endpoint = mock();
    private final CredentialReader credentials = mock();
    private final ConnectionUpkeep upkeep = mock();
    private final Receiver receiver = new Receiver(1, 2);
    private final BoundClients clients;
    private boolean inside;

    BoundClientsTest() {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(call -> {
            inside = true;
            return new SimpleTransactionStatus();
        });
        doAnswer(call -> {
                    inside = false;
                    return null;
                })
                .when(manager)
                .commit(any());
        var locks = mock(WorkspaceLocks.class);
        when(locks.holdActive(1)).thenReturn(true);
        when(row.getConfig()).thenReturn(config);
        when(row.getKind()).thenReturn(NOTEBOOK);
        when(row.getState()).thenReturn(ConnectionState.ACTIVE);
        when(row.getServerId()).thenReturn(3L);
        when(row.getVersion()).thenReturn(7L);
        when(row.getOrigin()).thenReturn(NotebookProvider.ORIGIN.toString());
        when(row.getProviderAccountId()).thenReturn("book");
        when(rows.findByIdAndWorkspaceId(2L, 1)).thenReturn(Optional.of(row));
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.of(7L));
        Optional<CredentialBundle> token = Optional.of(new CredentialBundle.BearerToken("example", null));
        when(credentials.credentialsOf(row)).thenAnswer(call -> {
            assertThat(inside).isTrue();
            return token;
        });
        ObjectProvider<Integration<?, ?, ?, ?>> providers = mock();
        when(providers.stream()).thenAnswer(call -> Stream.of(new NotebookProvider(Map.of()).integration()));
        ObjectProvider<ProviderTransport> transports = mock();
        when(transports.stream()).thenAnswer(call -> Stream.of(endpoint));
        when(endpoint.provider()).thenReturn("notebook");
        when(transport.principal()).thenReturn(new Principal(1, 2, 3, "notebook", "book", "bot"));
        when(endpoint.bind(
                        receiver,
                        3,
                        NotebookProvider.ORIGIN,
                        "book",
                        new ConnectionVersion(0, 0),
                        token,
                        ConnectionPurpose.WORK))
                .thenAnswer(call -> {
                    assertThat(inside).isFalse();
                    return transport;
                });
        ObjectProvider<WorkspaceApps> available = mock();
        when(available.getObject()).thenReturn(apps);
        ObjectProvider<ConnectionUpkeep> renewals = mock();
        when(renewals.getObject()).thenReturn(upkeep);
        clients = new BoundClients(
                rows,
                credentials,
                locks,
                new StoredConnectionLocks(rows, locks, mock(), mock()),
                available,
                new TransactionTemplate(manager),
                transports,
                providers,
                renewals);
    }

    /** The tool can be down when the token ends. That says nothing about access, unlike a connection that is gone. */
    @Test
    void reportsATokenThatCouldNotBeRenewedApartFromALostGrant() {
        var expired = new CredentialBundle.OAuthToken(UUID.randomUUID(), "old", "refresh", Instant.EPOCH);
        when(config.renewsToken()).thenReturn(true);
        when(config.kind()).thenReturn(NOTEBOOK);
        doReturn(Optional.of(expired)).when(credentials).credentialsOf(row);
        when(upkeep.refreshExpired(eq(1L), any(), eq(Instant.EPOCH))).thenReturn(true);
        assertThatThrownBy(() -> clients.open(receiver)).isInstanceOf(ExpiredCredentialException.class);

        when(row.getState()).thenReturn(ConnectionState.ACTIVE, ConnectionState.DISCONNECTED);
        assertThatThrownBy(() -> clients.open(receiver)).isExactlyInstanceOf(SecurityException.class);
        verify(endpoint, never()).bind(any(), anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void withdrawalOfThePinnedAppStopsExistingAndNewClientsUntilItReturns() {
        var app = UUID.randomUUID();
        when(config.oauthAppId()).thenReturn(app);
        when(apps.available(1, app)).thenReturn(true);
        var client = clients.open(receiver);
        var sync = clients.sync(receiver, SyncRun.Pass.FULL, mock(), ignored -> mock());
        when(apps.available(1, app)).thenReturn(false);
        assertThatThrownBy(() -> clients.open(receiver)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> client.send(NotebookProvider.FIND, "second")).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> sync.client().send(NotebookProvider.FIND, "second"))
                .isInstanceOf(SecurityException.class);
        verify(transport, never()).read(NotebookProvider.FIND, "second");
        when(apps.available(1, app)).thenReturn(true);
        when(transport.read(NotebookProvider.FIND, "third")).thenReturn(Optional.empty());
        assertThat(client.send(NotebookProvider.FIND, "third")).isEmpty();
    }

    @Test
    void bindsTheRenewedCredentialOnlyBeforeTheFirstRequest() {
        when(row.getCredentialsGeneration()).thenReturn(0L, 1L);
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.empty());
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 1)).thenReturn(Optional.of(7L));
        var next = mock(Transport.class);
        var principal = new Principal(1, 2, 3, "notebook", "book", "bot");
        when(next.principal()).thenReturn(principal);
        when(next.read(NotebookProvider.FIND, "first")).thenReturn(Optional.empty());
        when(endpoint.bind(
                        receiver,
                        3,
                        NotebookProvider.ORIGIN,
                        "book",
                        new ConnectionVersion(0, 1),
                        Optional.of(new CredentialBundle.BearerToken("example", null)),
                        ConnectionPurpose.WORK))
                .thenReturn(next);
        var client = clients.open(receiver);
        assertThat(client.send(NotebookProvider.FIND, "first")).isEmpty();
        verify(next).read(NotebookProvider.FIND, "first");
        verify(transport, never()).read(NotebookProvider.FIND, "first");
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 1)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> client.send(NotebookProvider.FIND, "second")).isInstanceOf(SecurityException.class);
        verify(next, never()).read(NotebookProvider.FIND, "second");
    }

    @Test
    void refusesTheNextRequestAfterRevocation() {
        when(transport.read(NotebookProvider.FIND, "first")).thenAnswer(call -> {
            assertThat(inside).isFalse();
            return Optional.empty();
        });
        var client = clients.open(receiver);
        assertThat(client.send(NotebookProvider.FIND, "first")).isEmpty();
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> client.send(NotebookProvider.FIND, "second")).isInstanceOf(SecurityException.class);
        verify(transport, never()).read(NotebookProvider.FIND, "second");
    }

    @Test
    void readCanBindDuringTokenInspectionAndStillChecksTheGrantBeforeSending() {
        var group = new GitLabConfig("https://gitlab.example.test", 42L, null);
        var checked = group.withTokenMetadata(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, true));
        when(row.getConfig()).thenReturn(group);
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenAnswer(call -> {
            when(row.getConfig()).thenReturn(checked);
            return Optional.of(8L);
        });
        var client = clients.open(receiver);
        when(transport.read(NotebookProvider.FIND, "first")).thenReturn(Optional.empty());
        assertThat(client.send(NotebookProvider.FIND, "first")).isEmpty();

        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.of(9L));
        when(row.getConfig()).thenReturn(checked.withGitlabGroupId(43L));
        assertThatThrownBy(() -> client.send(NotebookProvider.FIND, "second")).isInstanceOf(SecurityException.class);
        when(row.getConfig()).thenReturn(checked);
        when(row.getServerId()).thenReturn(4L);
        assertThatThrownBy(() -> client.send(NotebookProvider.FIND, "second")).isInstanceOf(SecurityException.class);
        when(row.getServerId()).thenReturn(3L);
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> client.send(NotebookProvider.FIND, "second")).isInstanceOf(SecurityException.class);
        verify(transport, never()).read(NotebookProvider.FIND, "second");
    }

    @Test
    void tokenInspectionBetweenBindAndSendAllowsAReadButFencesTheWrite() {
        var group = new GitLabConfig("https://gitlab.example.test", 42L, null);
        when(row.getConfig()).thenReturn(group);
        var client = clients.open(receiver);
        when(row.getConfig())
                .thenReturn(group.withTokenMetadata(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, true)));
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.of(8L));
        when(transport.read(NotebookProvider.FIND, "first")).thenReturn(Optional.empty());
        assertThat(client.send(NotebookProvider.FIND, "first")).isEmpty();

        var actions = new ActionDispatcher(
                new NotebookProvider(Map.of()).integration().actions(), ignored -> Optional.empty());
        var message = new NotebookProvider.Message("note", Optional.empty(), "", new Location("note", "line"), "text");
        var comment = new UnconfirmedAction<>(client.principal(), "comment", "key", "marker", message);
        assertThatThrownBy(() -> actions.perform(comment, client, ignored -> {}))
                .isInstanceOf(SecurityException.class)
                .hasMessage("The connection grant changed");
        verify(transport, never()).change(NotebookProvider.COMMENT, new NotebookProvider.Write("key", message));
    }

    @Test
    void firstSyncCanBindWhileTheTokenCheckReportsItsResult() {
        var group = new GitLabConfig("https://gitlab.example.test", 42L, null);
        var checked = group.withTokenMetadata(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, true));
        when(row.getConfig()).thenReturn(group);
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenAnswer(call -> {
            when(row.getConfig()).thenReturn(checked);
            return Optional.of(8L);
        });
        var sync = clients.sync(receiver, SyncRun.Pass.FULL, mock(), ignored -> mock());
        when(transport.read(NotebookProvider.FIND, "first")).thenReturn(Optional.empty());
        assertThat(sync.client().send(NotebookProvider.FIND, "first")).isEmpty();

        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.of(9L));
        when(row.getConfig()).thenReturn(checked.withGitlabGroupId(43L));
        assertThatThrownBy(() -> sync.client().send(NotebookProvider.FIND, "second"))
                .isInstanceOf(SecurityException.class);
        verify(transport, never()).read(NotebookProvider.FIND, "second");
    }

    @Test
    void syncKeepsReadingAfterTheAdminEnablesReviewsButStopsAfterAnInstallationChange() {
        var sync = clients.sync(receiver, SyncRun.Pass.FULL, mock(), ignored -> mock());
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.of(8L));
        when(transport.read(NotebookProvider.FIND, "first")).thenReturn(Optional.empty());
        assertThat(sync.client().send(NotebookProvider.FIND, "first")).isEmpty();
        when(row.getProviderAccountId()).thenReturn("replacement");
        assertThatThrownBy(() -> sync.client().send(NotebookProvider.FIND, "second"))
                .isInstanceOf(SecurityException.class);
        verify(transport, never()).read(NotebookProvider.FIND, "second");
    }

    @Test
    void aPauseStopsNewClientsAndARunningSyncUntilTheResume() {
        var sync = clients.sync(receiver, SyncRun.Pass.FULL, mock(), ignored -> mock());
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.of(8L));
        when(row.isPaused()).thenReturn(true);
        assertThatThrownBy(() -> sync.client().send(NotebookProvider.FIND, "first"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> clients.open(receiver)).isInstanceOf(SecurityException.class);
        verify(transport, never()).read(NotebookProvider.FIND, "first");
        when(row.isPaused()).thenReturn(false);
        when(transport.read(NotebookProvider.FIND, "second")).thenReturn(Optional.empty());
        assertThat(sync.client().send(NotebookProvider.FIND, "second")).isEmpty();
    }

    @Test
    void aPausedConnectionOpensOnlyToTakeBackWhatHephaestusWrote() {
        when(row.isPaused()).thenReturn(true);
        when(endpoint.bind(
                        receiver,
                        3,
                        NotebookProvider.ORIGIN,
                        "book",
                        new ConnectionVersion(0, 0),
                        Optional.of(new CredentialBundle.BearerToken("example", null)),
                        ConnectionPurpose.PERSON_ERASURE))
                .thenReturn(transport);
        var owner = new Principal(1, 2, 3, "notebook", "book", "bot");
        assertThatThrownBy(() -> clients.open(owner)).isInstanceOf(SecurityException.class);

        var client = clients.openForRemoval(owner);
        when(transport.read(NotebookProvider.FIND, "first")).thenReturn(Optional.empty());
        assertThat(client.send(NotebookProvider.FIND, "first")).isEmpty();

        assertThatThrownBy(() -> clients.openForRemoval(new Principal(1, 2, 3, "notebook", "book", "another account")))
                .isInstanceOf(SecurityException.class);
        when(row.getState()).thenReturn(ConnectionState.DISCONNECTED);
        assertThatThrownBy(() -> clients.openForRemoval(owner)).isInstanceOf(SecurityException.class);
    }

    @Test
    void refusesAChangedGrantOrAChangedPrincipal() {
        var client = clients.open(receiver);
        when(transport.principal()).thenReturn(new Principal(1, 2, 3, "notebook", "book", "elsewhere"));
        assertThatThrownBy(() -> client.send(NotebookProvider.FIND, "second")).isInstanceOf(SecurityException.class);
        when(rows.shareGrant(1, 2, "NOTEBOOK", 0, 0)).thenReturn(Optional.of(8L));
        assertThatThrownBy(() -> clients.open(receiver)).isInstanceOf(SecurityException.class);
    }
}
