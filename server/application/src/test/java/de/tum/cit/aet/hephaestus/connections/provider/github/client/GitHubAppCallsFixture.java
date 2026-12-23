package de.tum.cit.aet.hephaestus.connections.provider.github.client;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReadsFixture;
import java.time.Clock;
import org.springframework.web.reactive.function.client.WebClient;

/** The App itself over a GitHub that the test answers for. Its JWT is {@code app-jwt}. */
public final class GitHubAppCallsFixture {
    private GitHubAppCallsFixture() {}

    public static GitHubAppCalls over(WebClient.Builder github) {
        return over(github, Clock.systemUTC());
    }

    /** As {@link #over(WebClient.Builder)}, with the time of the test for GitHub's limits. */
    public static GitHubAppCalls over(WebClient.Builder github, Clock clock) {
        var key = mock(GitHubAppKey.class);
        lenient().when(key.isConfigured()).thenReturn(true);
        lenient().when(key.appId()).thenReturn(7L);
        lenient().when(key.jwt()).thenReturn("app-jwt");
        return over(github, key, GitHubCallsFixture.limits(clock));
    }

    /** The App without a key. A call ends before it leaves. */
    public static GitHubAppCalls notConfigured() {
        return over(
                WebClient.builder(),
                new GitHubAppKey(new GitHubProperties(new GitHubProperties.App(0, null, null, null, null, null))),
                GitHubCallsFixture.limits(Clock.systemUTC()));
    }

    static GitHubAppCalls over(WebClient.Builder github, GitHubAppKey key, GitHubLimits limits) {
        return new GitHubAppCalls(key, new GitHubRest(limits, ProviderReadsFixture.withoutWaits(), github.clone()));
    }
}
