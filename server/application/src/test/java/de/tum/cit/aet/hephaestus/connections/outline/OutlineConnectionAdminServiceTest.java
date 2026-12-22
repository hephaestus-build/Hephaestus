package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCommands;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionModeConflictException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineApiClient.OutlineTokenDescription;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class OutlineConnectionAdminServiceTest extends BaseUnitTest {

    private static final long WS = 7L;
    private static final long CONNECTION_ID = 42L;
    private static final String SERVER_URL = "https://outline.example.test";
    private static final ConnectionGrant CHECKED = new ConnectionGrant(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 3L);

    @Mock
    private ConnectionService connectionService;

    @Mock
    private OutlineApiClient apiClient;

    @Mock
    private ConnectionCommands connectionCommands;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Mock
    private Connection connection;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private CredentialReader credentials;

    @Mock
    private ConnectionGrants grants;

    @Mock
    private WorkspaceLocks workspaces;

    private OutlineConnectionAdminService service() {
        lenient().when(connection.getInstanceKey()).thenReturn("team-1");
        lenient().when(connection.getState()).thenReturn(IntegrationState.ACTIVE);
        lenient().when(connection.getId()).thenReturn(CONNECTION_ID);
        lenient().when(connection.grant()).thenReturn(CHECKED);
        lenient()
                .when(connection.getConfig())
                .thenReturn(new ConnectionConfig.OutlineConfig(SERVER_URL, null, null, Set.of()));
        lenient().when(connections.findConnected(WS, IntegrationKind.OUTLINE)).thenReturn(List.of(connection));
        return new OutlineConnectionAdminService(
                new OutlineConnectionResolver(connections, grants, credentials, workspaces),
                connectionService,
                connectionCommands,
                apiClient,
                transactionTemplate);
    }

    private void storedToken(String token) {
        when(credentials.credentialsOf(connection)).thenReturn(Optional.of(new BearerToken(token, null)));
    }

    @Test
    void shouldRefuseBothKeysBeforeContactingEitherServerWhenTheWorkspaceHasTwoBindings() {
        var admin = service();
        Connection other = mock(Connection.class);
        when(connections.findConnected(WS, IntegrationKind.OUTLINE))
                .thenReturn(List.of(connection, other))
                .thenReturn(List.of(other, connection));

        assertThatThrownBy(() -> admin.tokenStatus(WS)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> admin.replaceToken(WS, "ol_new", 1L)).isInstanceOf(EntityNotFoundException.class);

        verifyNoInteractions(credentials, apiClient, transactionTemplate, connectionCommands, connectionService);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void tokenStatus_rejectedToken_isNotAccepted_ratherThanAnError(int refusal) {
        OutlineConnectionAdminService service = service();
        storedToken("ol_dead_key");
        doThrow(wireFailure(refusal)).when(apiClient).validateToken(SERVER_URL, "ol_dead_key");

        OutlineTokenStatusDTO status = service.tokenStatus(WS);

        assertThat(status.accepted()).isFalse();
        assertThat(status.name()).isNull();
        assertThat(status.expiresAt()).isNull();
        verify(apiClient, never()).describeToken(any(), any());
    }

    @ParameterizedTest
    @MethodSource("failuresThatSayNothingAboutTheKey")
    void shouldReportTheFailureInsteadOfARefusedKeyWhenOutlineCannotAnswer(OutlineApiException failure) {
        OutlineConnectionAdminService service = service();
        storedToken("ol_live_key");
        doThrow(failure).when(apiClient).validateToken(SERVER_URL, "ol_live_key");

        assertThatThrownBy(() -> service.tokenStatus(WS)).isSameAs(failure);
    }

    private static Stream<OutlineApiException> failuresThatSayNothingAboutTheKey() {
        return Stream.of(
                wireFailure(500),
                wireFailure(404),
                new OutlineApiException("Could not reach the Outline server", new IOException("timeout"), true),
                new OutlineApiException("Outline auth.info returned no team for this token"),
                new OutlineRateLimitedException(Duration.ofSeconds(5), null));
    }

    private static OutlineApiException wireFailure(int status) {
        return new OutlineApiException(
                "Outline /api/auth.info failed (HTTP " + status + ")",
                WebClientResponseException.create(status, "failed", HttpHeaders.EMPTY, new byte[0], null),
                status >= 500);
    }

    @Test
    void shouldStopBeforeProbingMetadataIfTheStoredKeyChangedDuringValidation() {
        var admin = service();
        storedToken("ol_live_key");
        when(apiClient.validateToken(SERVER_URL, "ol_live_key")).thenAnswer(invocation -> {
            when(connection.grant()).thenReturn(new ConnectionGrant(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L));
            return new OutlineApiClient.OutlineIdentity("team-1", "Acme", "user-1");
        });

        assertThatThrownBy(() -> admin.tokenStatus(WS)).isInstanceOf(ConnectionModeConflictException.class);
        verify(apiClient, never()).describeToken(any(), any());
    }

    @Test
    void tokenStatus_acceptedAndDescribable_carriesTheKeysMetadata() {
        OutlineConnectionAdminService service = service();
        storedToken("ol_live_key");
        Instant expiresAt = Instant.parse("2026-12-01T10:00:00Z");
        Instant lastActiveAt = Instant.parse("2026-07-13T08:30:00Z");
        when(apiClient.describeToken(SERVER_URL, "ol_live_key"))
                .thenReturn(Optional.of(new OutlineTokenDescription("Hephaestus", "ab12", expiresAt, lastActiveAt)));

        OutlineTokenStatusDTO status = service.tokenStatus(WS);

        assertThat(status.accepted()).isTrue();
        // Resolve once, then recheck the same grant before validation and metadata.
        verify(connections, times(3)).findConnected(WS, IntegrationKind.OUTLINE);
        verify(credentials).credentialsOf(connection);
        assertThat(status.name()).isEqualTo("Hephaestus");
        assertThat(status.last4()).isEqualTo("ab12");
        assertThat(status.expiresAt()).isEqualTo(expiresAt);
        assertThat(status.lastActiveAt()).isEqualTo(lastActiveAt);
    }

    @Test
    void tokenStatus_acceptedButUndescribable_isAcceptedWithoutMetadata() {
        OutlineConnectionAdminService service = service();
        storedToken("ol_scoped_key");
        when(apiClient.describeToken(SERVER_URL, "ol_scoped_key")).thenReturn(Optional.empty());

        OutlineTokenStatusDTO status = service.tokenStatus(WS);

        assertThat(status.accepted()).isTrue();
        assertThat(status.name()).isNull();
        assertThat(status.last4()).isNull();
        assertThat(status.expiresAt()).isNull();
        assertThat(status.lastActiveAt()).isNull();
    }

    @Test
    void tokenStatus_acceptedButMetadataProbeFails_isAcceptedWithoutMetadata_notAnError() {
        OutlineConnectionAdminService service = service();
        storedToken("ol_live_key");
        when(apiClient.describeToken(SERVER_URL, "ol_live_key")).thenThrow(wireFailure(500));

        OutlineTokenStatusDTO status = service.tokenStatus(WS);

        assertThat(status.accepted()).isTrue();
        assertThat(status.name()).isNull();
        assertThat(status.last4()).isNull();
        assertThat(status.expiresAt()).isNull();
        assertThat(status.lastActiveAt()).isNull();
    }

    @Test
    void shouldNotReportARefusedKeyWhenNoKeyIsStored() {
        OutlineConnectionAdminService service = service();
        when(credentials.credentialsOf(connection)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.tokenStatus(WS)).isInstanceOf(EntityNotFoundException.class);
        verify(apiClient, never()).validateToken(any(), any());
    }

    @Test
    void tokenStatus_withoutActiveConnection_isNotFound() {
        OutlineConnectionAdminService service = service();
        when(connections.findConnected(WS, IntegrationKind.OUTLINE)).thenReturn(List.of());

        assertThatThrownBy(() -> service.tokenStatus(WS)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldSayThatOutlineRefusedTheKeyAndStoreNothingWhenTheNewKeyIsRejected() {
        OutlineConnectionAdminService service = service();
        doThrow(wireFailure(401)).when(apiClient).validateToken(SERVER_URL, "ol_typo");

        assertThatThrownBy(() -> service.replaceToken(WS, "ol_typo", 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Outline does not accept this key. Check that you copied all of it.");
        verify(connectionService, never()).rotateBearerToken(anyLong(), any(), any(), any());
    }

    @Test
    void shouldStoreNothingWhenTheConnectionChangedWhileTheKeyWasChecked() {
        OutlineConnectionAdminService service = service();
        lenient().when(connection.getInstanceKey()).thenReturn("team-1");
        when(apiClient.validateToken(SERVER_URL, "ol_new"))
                .thenReturn(new OutlineApiClient.OutlineIdentity("team-1", "Acme", "user-1"));
        // The grant no longer matches: another admin reconnected or replaced the key in between.
        when(connectionService.rotateBearerToken(
                        eq(WS), eq(IntegrationKind.OUTLINE), eq(new BearerToken("ol_new", null)), eq(CHECKED)))
                .thenReturn(Optional.empty());
        doAnswer(invocation -> {
                    Consumer<TransactionStatus> work = invocation.getArgument(0);
                    work.accept(mock(TransactionStatus.class));
                    return null;
                })
                .when(transactionTemplate)
                .executeWithoutResult(any());

        assertThatThrownBy(() -> service.replaceToken(WS, "ol_new", 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("The Outline connection changed");
        verify(connectionCommands, never()).recordAdministrativeChange(any(), any(), anyLong(), any(), any());
    }
}
