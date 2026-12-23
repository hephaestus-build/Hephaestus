package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubLimits;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.Optional;
import org.springframework.web.reactive.function.client.WebClient;

/** The client of the application over a GitHub that the test answers for. */
public final class GitHubCallsFixture {
    private GitHubCallsFixture() {}

    /** Each workspace has a connection with {@code token}, and so has each installation. */
    public static GitHubCalls over(WebClient.Builder github, String token) {
        var tokens = mock(GitHubAppTokenService.class);
        lenient().when(tokens.installationToken(anyLong())).thenReturn(token);
        return over(github, token, tokens);
    }

    /** As {@link #over(WebClient.Builder, String)}, but {@code tokens} answers for each installation. */
    public static GitHubCalls over(WebClient.Builder github, String token, GitHubAppTokenService tokens) {
        var connections = mock(SourceCredentials.class);
        lenient()
                .when(connections.withToken(anyLong()))
                .thenReturn(Optional.of(new SourceAccess(
                        SourceConnectionFixtures.token(IntegrationKind.GITHUB, 10L, "https://github.com"),
                        new BearerToken(token, null))));
        return new GitHubRestCalls(
                connections,
                tokens,
                mock(ConnectionProblemRecorder.class),
                limits(Clock.systemUTC()),
                ProviderReadsFixture.withoutWaits(),
                github);
    }

    static GitHubLimits limits(Clock clock) {
        return new GitHubLimits(new ProviderLimits(clock), new SimpleMeterRegistry(), clock);
    }
}
