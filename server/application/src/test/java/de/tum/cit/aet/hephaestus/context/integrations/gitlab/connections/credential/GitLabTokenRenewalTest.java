package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.Look;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.NoAnswer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.Renewal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.Token;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.Credentials;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.RotatedToken;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.TokenInfo;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class GitLabTokenRenewalTest extends BaseUnitTest {
    private static final LocalDate END = LocalDate.of(2027, 3, 22);
    private static final Token TOKEN = new Token(
            1L, new GitLabConfig("https://gitlab.example.com", 42L, null), new BearerToken("glpat-stored", null));
    private static final Credentials SENT = new Credentials(1L, "https://gitlab.example.com", "glpat-stored");

    @Mock
    private GitLabTokenRotationClient client;

    private GitLabTokenRenewal renewal;

    @BeforeEach
    void setUp() {
        renewal = new GitLabTokenRenewal(client, new GitLabTokenRotationProperties(7, 90));
    }

    @Test
    void shouldAskTheServerOfTheConnectionWithItsToken() {
        when(client.probe(SENT)).thenReturn(new TokenInfo(1L, 2L, END));
        when(client.rotateToken(SENT, END)).thenReturn(new RotatedToken("glpat-new", END));

        when(client.belongsToProjectBot(SENT)).thenReturn(true);

        assertThat(renewal.look(TOKEN)).isEqualTo(new Look.Accepted(END, true));
        assertThat(renewal.renew(TOKEN, END))
                .isEqualTo(new Renewal.Renewed(
                        new BearerToken("glpat-new", END.atStartOfDay().toInstant(ZoneOffset.UTC))));
    }

    @Test
    void shouldAskOnlyOnceWhoseTokenItIs() {
        var known = new GitLabConfig("https://gitlab.example.com", 42L, new TokenMetadata(END, Instant.EPOCH, false));
        when(client.probe(SENT)).thenReturn(new TokenInfo(1L, 2L, END));

        assertThat(renewal.look(new Token(1L, known, TOKEN.credential()))).isEqualTo(new Look.Accepted(END, false));

        verify(client, never()).belongsToProjectBot(any());
    }

    @Test
    void shouldAcceptTheTokenAlsoWhenGitLabDoesNotSayWhoseItIs() {
        when(client.probe(SENT)).thenReturn(new TokenInfo(1L, 2L, END));
        when(client.belongsToProjectBot(SENT)).thenThrow(new IllegalStateException("no type"));

        assertThat(renewal.look(TOKEN)).isEqualTo(new Look.Accepted(END, null));
    }

    /** A 403 refuses one call and says nothing about the token. */
    @ParameterizedTest
    @CsvSource({"401, true", "403, false", "503, false"})
    void shouldCallATokenRefusedOnlyWhenGitLabDoesNotAcceptIt(int status, boolean refused) {
        var failure = WebClientResponseException.create(status, "", HttpHeaders.EMPTY, new byte[0], null);
        when(client.probe(any())).thenThrow(failure);
        when(client.rotateToken(any(), any())).thenThrow(failure);

        assertThat(renewal.look(TOKEN)).isEqualTo(new NoAnswer(refused, status));
        assertThat(renewal.renew(TOKEN, END)).isEqualTo(new NoAnswer(refused, status));
    }

    /** GitLab ends no token for a request that it limits, so the token stays usable. */
    @Test
    void shouldSayThatALimitStoppedTheRenewal() {
        when(client.rotateToken(any(), any())).thenThrow(new ProviderReply.ThrottleException(Instant.EPOCH));

        assertThat(renewal.renew(TOKEN, END)).isEqualTo(new Renewal.Limited());
    }
}
