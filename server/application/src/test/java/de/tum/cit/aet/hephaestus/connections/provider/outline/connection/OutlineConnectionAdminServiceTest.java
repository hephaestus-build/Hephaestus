package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionModeConflictException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient.OutlineTokenDescription;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class OutlineConnectionAdminServiceTest extends BaseUnitTest {

    private static final long WS = 7L;
    private static final long CONNECTION_ID = 42L;
    private static final String SERVER_URL = "https://outline.example.test";
    private static final ConnectionFencingToken CHECKED =
            new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 3L);

    @Mock
    private OutlineApiClient apiClient;

    @Mock
    private StoredConnectionQuery connections;

    @Mock
    private CredentialReader credentials;

    private OutlineConnectionAdminService service() {
        connected(CHECKED);
        return new OutlineConnectionAdminService(
                new OutlineConnectionResolver(
                        connections,
                        mock(ConnectionWebhooks.class),
                        credentials,
                        new OutlineOriginPolicy(Set.of(SERVER_URL)),
                        WorkspaceSummaryFixtures.active(WS),
                        mock(ConnectionProblemRecorder.class)),
                apiClient);
    }

    private void connected(ConnectionFencingToken token) {
        lenient()
                .when(connections.findActive(WS, IntegrationKind.OUTLINE))
                .thenReturn(Optional.of(OutlineClientFixture.connection(new Grant(WS, "team-1", SERVER_URL, token))));
    }

    private void storedToken(String token) {
        when(credentials.findBearerToken(any())).thenReturn(Optional.of(new BearerToken(token, null)));
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void tokenStatus_rejectedToken_isNotAccepted_ratherThanAnError(int refusal) {
        OutlineConnectionAdminService service = service();
        storedToken("ol_dead_key");
        doThrow(wireFailure(refusal)).when(apiClient).validateToken(SERVER_URL, "ol_dead_key");

        OutlineApiKeyStatusDTO status = service.tokenStatus(WS);

        assertThat(status.accepted()).isFalse();
        assertThat(status.name()).isNull();
        assertThat(status.expiresAt()).isNull();
        verify(apiClient, never()).describeToken(any(), any());
    }

    @ParameterizedTest
    @MethodSource("failuresThatSayNothingAboutTheKey")
    void shouldReportTheFailureInsteadOfARefusedKeyWhenOutlineCannotAnswer(RuntimeException failure) {
        OutlineConnectionAdminService service = service();
        storedToken("ol_live_key");
        doThrow(failure).when(apiClient).validateToken(SERVER_URL, "ol_live_key");

        assertThatThrownBy(() -> service.tokenStatus(WS)).isSameAs(failure);
    }

    private static Stream<RuntimeException> failuresThatSayNothingAboutTheKey() {
        return Stream.of(
                wireFailure(500),
                wireFailure(404),
                new OutlineApiException("Could not reach the Outline server", new IOException("timeout")),
                new OutlineApiException("Outline auth.info returned no team for this API key"),
                new ThrottleException(Instant.parse("2026-12-22T12:00:00Z")));
    }

    private static OutlineApiException wireFailure(int status) {
        return new OutlineApiException(
                "Outline /api/auth.info failed (HTTP " + status + ")",
                WebClientResponseException.create(status, "failed", HttpHeaders.EMPTY, new byte[0], null));
    }

    @Test
    void shouldStopBeforeProbingMetadataIfTheStoredKeyChangedDuringValidation() {
        var admin = service();
        storedToken("ol_live_key");
        when(apiClient.validateToken(SERVER_URL, "ol_live_key")).thenAnswer(invocation -> {
            connected(new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L));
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

        OutlineApiKeyStatusDTO status = service.tokenStatus(WS);

        assertThat(status.accepted()).isTrue();
        // Resolve once, read the key of that grant, then recheck the grant before validation and metadata.
        verify(connections, times(4)).findActive(WS, IntegrationKind.OUTLINE);
        verify(credentials).findBearerToken(any());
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

        OutlineApiKeyStatusDTO status = service.tokenStatus(WS);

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

        OutlineApiKeyStatusDTO status = service.tokenStatus(WS);

        assertThat(status.accepted()).isTrue();
        assertThat(status.name()).isNull();
        assertThat(status.last4()).isNull();
        assertThat(status.expiresAt()).isNull();
        assertThat(status.lastActiveAt()).isNull();
    }

    @Test
    void shouldNotReportARefusedKeyWhenNoKeyIsStored() {
        OutlineConnectionAdminService service = service();
        when(credentials.findBearerToken(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.tokenStatus(WS)).isInstanceOf(EntityNotFoundException.class);
        verify(apiClient, never()).validateToken(any(), any());
    }

    @Test
    void tokenStatus_withoutActiveConnection_isNotFound() {
        OutlineConnectionAdminService service = service();
        when(connections.findActive(WS, IntegrationKind.OUTLINE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.tokenStatus(WS)).isInstanceOf(EntityNotFoundException.class);
    }
}
