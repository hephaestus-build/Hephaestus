package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderReadsFixture;
import java.time.Clock;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

/** The App itself over a GitHub that the test answers for. Its JWT is {@code app-jwt}. */
public final class GitHubAppCallsFixture {
    private GitHubAppCallsFixture() {}

    public static GitHubAppCalls over(ExchangeFilterFunction github) {
        return over(github, Clock.systemUTC());
    }

    /** As {@link #over(ExchangeFilterFunction)}, with the time of the test for GitHub's limits. */
    public static GitHubAppCalls over(ExchangeFilterFunction github, Clock clock) {
        var key = mock(GitHubAppKey.class);
        lenient().when(key.isConfigured()).thenReturn(true);
        lenient().when(key.appId()).thenReturn(7L);
        lenient().when(key.jwt()).thenReturn("app-jwt");
        return over(github, key, GitHubCallsFixture.limits(clock));
    }

    /** The App without a key. A call ends before it leaves. */
    public static GitHubAppCalls notConfigured() {
        return over(
                (_, _) -> Mono.error(new AssertionError("A call without a key left the server")),
                new GitHubAppKey(new GitHubProperties(new GitHubProperties.App(0, null, null, null, null, null))),
                GitHubCallsFixture.limits(Clock.systemUTC()));
    }

    static GitHubAppCalls over(ExchangeFilterFunction github, GitHubAppKey key, GitHubLimits limits) {
        return new GitHubAppCalls(
                key, new GitHubRest(limits, ProviderReadsFixture.withoutWaits(), GitHubCallsFixture.client(github)));
    }
}
