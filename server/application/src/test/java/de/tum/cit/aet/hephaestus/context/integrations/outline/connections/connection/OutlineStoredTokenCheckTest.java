package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTokenStateDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.StoredTokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient.OutlineTokenDescription;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class OutlineStoredTokenCheckTest extends BaseUnitTest {

    private static final long WS = 7L;
    private static final long CONNECTION_ID = 42L;
    private static final String SERVER_URL = "https://outline.example.test";
    private static final ConnectionFencingToken CHECKED =
            new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 3L);

    @Mock
    private OutlineApiClient apiClient;

    private final ConnectedWorkspaces workspaces = new ConnectedWorkspaces();

    private OutlineStoredTokenCheck service() {
        connected(CHECKED, null);
        return new OutlineStoredTokenCheck(
                new OutlineConnectionResolver(
                        workspaces.query(),
                        workspaces,
                        new OutlineOriginPolicy(Set.of(SERVER_URL)),
                        mock(ConnectionProblemRecorder.class)),
                apiClient);
    }

    private void connected(ConnectionFencingToken fence, @Nullable String token) {
        workspaces.connect(
                OutlineClientFixture.connection(OutlineClientFixture.access(WS, "team-1", SERVER_URL, fence)), token);
    }

    private void storedToken(String token) {
        connected(CHECKED, token);
    }

    private static ConnectionTokenStateDTO state(OutlineStoredTokenCheck check) {
        return ((Answer.Known) check.check(WS, CONNECTION_ID)).state();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void tokenStatus_rejectedToken_isNotAccepted_ratherThanAnError(int refusal) {
        OutlineStoredTokenCheck service = service();
        storedToken("ol_dead_key");
        doThrow(wireFailure(refusal)).when(apiClient).validateToken(SERVER_URL, "ol_dead_key");

        ConnectionTokenStateDTO status = state(service);

        assertThat(status.accepted()).isFalse();
        assertThat(status.name()).isNull();
        assertThat(status.expiresAt()).isNull();
        verify(apiClient, never()).describeToken(any(), any());
    }

    @ParameterizedTest
    @MethodSource("failuresThatSayNothingAboutTheKey")
    void shouldReportTheFailureInsteadOfARefusedKeyWhenOutlineCannotAnswer(RuntimeException failure) {
        OutlineStoredTokenCheck service = service();
        storedToken("ol_live_key");
        doThrow(failure).when(apiClient).validateToken(SERVER_URL, "ol_live_key");

        var unknown = (Answer.Unknown) service.check(WS, CONNECTION_ID);

        var limit = unknown.why().limit();
        assertThat(limit == null ? null : limit.until())
                .isEqualTo(failure instanceof ThrottleException throttled ? throttled.until() : null);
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
            connected(new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 2L, 4L), "ol_next_key");
            return new OutlineApiClient.OutlineIdentity("team-1", "Acme", "user-1");
        });

        assertThatThrownBy(() -> admin.check(WS, CONNECTION_ID)).isInstanceOf(ConnectionEndedException.class);
        verify(apiClient, never()).describeToken(any(), any());
    }

    private void accepted(String token) {
        storedToken(token);
        when(apiClient.validateToken(SERVER_URL, token))
                .thenReturn(new OutlineApiClient.OutlineIdentity("team-1", "Acme", "user-1"));
    }

    @Test
    void refusesAnotherTeamBeforeReadingKeyDetails() {
        var admin = service();
        storedToken("ol_other");
        when(apiClient.validateToken(SERVER_URL, "ol_other"))
                .thenReturn(new OutlineApiClient.OutlineIdentity("team-2", "Other", "user-1"));
        assertThat(state(admin).accepted()).isFalse();
        verify(apiClient, never()).describeToken(any(), any());
    }

    @Test
    void cannotConfirmAKeyWithoutAnActiveOwner() {
        var admin = service();
        storedToken("ol_owner");
        when(apiClient.validateToken(SERVER_URL, "ol_owner"))
                .thenReturn(new OutlineApiClient.OutlineIdentity("team-1", "Acme", null));
        assertThat(admin.check(WS, CONNECTION_ID)).isInstanceOf(Answer.Unknown.class);
        verify(apiClient, never()).describeToken(any(), any());
    }

    @Test
    void tokenStatus_acceptedAndDescribable_carriesTheKeysMetadata() {
        OutlineStoredTokenCheck service = service();
        accepted("ol_live_key");
        Instant expiresAt = Instant.parse("2026-12-01T10:00:00Z");
        Instant lastActiveAt = Instant.parse("2026-07-13T08:30:00Z");
        when(apiClient.describeToken(SERVER_URL, "ol_live_key"))
                .thenReturn(Optional.of(new OutlineTokenDescription("Hephaestus", "ab12", expiresAt, lastActiveAt)));

        ConnectionTokenStateDTO status = state(service);

        assertThat(status.accepted()).isTrue();
        assertThat(workspaces.tokenReads()).isOne();
        assertThat(status.name()).isEqualTo("Hephaestus");
        assertThat(status.last4()).isEqualTo("ab12");
        assertThat(status.expiresAt()).isEqualTo(expiresAt);
        assertThat(status.lastActiveAt()).isEqualTo(lastActiveAt);
    }

    @Test
    void tokenStatus_acceptedButUndescribable_isAcceptedWithoutMetadata() {
        OutlineStoredTokenCheck service = service();
        accepted("ol_scoped_key");
        when(apiClient.describeToken(SERVER_URL, "ol_scoped_key")).thenReturn(Optional.empty());

        ConnectionTokenStateDTO status = state(service);

        assertThat(status.accepted()).isTrue();
        assertThat(status.name()).isNull();
        assertThat(status.last4()).isNull();
        assertThat(status.expiresAt()).isNull();
        assertThat(status.lastActiveAt()).isNull();
    }

    @Test
    void tokenStatus_acceptedButMetadataProbeFails_isAcceptedWithoutMetadata_notAnError() {
        OutlineStoredTokenCheck service = service();
        accepted("ol_live_key");
        when(apiClient.describeToken(SERVER_URL, "ol_live_key")).thenThrow(wireFailure(500));

        ConnectionTokenStateDTO status = state(service);

        assertThat(status.accepted()).isTrue();
        assertThat(status.name()).isNull();
        assertThat(status.last4()).isNull();
        assertThat(status.expiresAt()).isNull();
        assertThat(status.lastActiveAt()).isNull();
    }

    @Test
    void shouldNotReportARefusedKeyWhenNoKeyIsStored() {
        OutlineStoredTokenCheck service = service();

        assertThatThrownBy(() -> service.check(WS, CONNECTION_ID)).isInstanceOf(EntityNotFoundException.class);
        verify(apiClient, never()).validateToken(any(), any());
    }

    @Test
    void tokenStatus_withoutActiveConnection_isNotFound() {
        OutlineStoredTokenCheck service = service();
        workspaces.disconnect(WS);

        assertThatThrownBy(() -> service.check(WS, CONNECTION_ID)).isInstanceOf(EntityNotFoundException.class);
    }
}
