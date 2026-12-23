package de.tum.cit.aet.hephaestus.work.scm.github.common;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.graphql.client.HttpGraphQlClient;

class GitHubGraphQlClientProviderTest extends BaseUnitTest {
    private final GitHubCalls gitHub = mock(GitHubCalls.class);
    private final GitHubGraphQlClientProvider provider = new GitHubGraphQlClientProvider(gitHub);

    @Test
    void shouldReadForARestoreWithoutTheConnectionSoThatARefusalReachesNoConnection() {
        var ofToken = mock(HttpGraphQlClient.class);
        var ofInstallation = mock(HttpGraphQlClient.class);
        var accessOfToken = accessWith(ofToken);
        var accessOfInstallation = accessWith(ofInstallation);
        when(gitHub.ofToken("stored")).thenReturn(accessOfToken);
        when(gitHub.ofInstallation(7L)).thenReturn(accessOfInstallation);

        assertThat(provider.forRestoreRead(
                        new SourceAccess(gitHubToken(1L, "https://github.com"), new BearerToken("stored", null))))
                .isSameAs(ofToken);
        assertThat(provider.forRestoreRead(new SourceAccess(gitHubApp(1L, 7L), null)))
                .isSameAs(ofInstallation);
    }

    @Test
    void shouldRefuseARestoreReadWithTheCredentialOfAnotherProviderOrWithNone() {
        var gitLab = new SourceAccess(gitLab(1L, 41L, "https://other.example.test"), new BearerToken("stored", null));
        var app = new SourceAccess(gitHubApp(1L, null), null);

        assertThatThrownBy(() -> provider.forRestoreRead(gitLab)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> provider.forRestoreRead(app)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(gitHub);
    }

    /** GitHub gives a large installation more than 5000 calls, so an unknown count is that number only before the first answer. */
    @ParameterizedTest
    @CsvSource({
        "5000, 99, 99, true",
        "5000, 100, 100, false",
        "12500, , 12500, false",
        ", , 5000, false",
    })
    void shouldStopASyncOnlyWhenFewCallsAreLeft(
            @Nullable Integer limit, @Nullable Integer remaining, int expected, boolean critical) {
        when(gitHub.limitOf(42L)).thenReturn(count(limit, remaining, null));

        assertThat(provider.getRateLimitRemaining(42L)).isEqualTo(expected);
        assertThat(provider.isRateLimitCritical(42L)).isEqualTo(critical);
    }

    @Test
    void shouldAssumeCallsAreLeftBeforeGitHubHasAnswered() throws Exception {
        when(gitHub.limitOf(42L)).thenReturn(Optional.empty());

        assertThat(provider.isRateLimitCritical(42L)).isFalse();
        assertThat(provider.getRateLimitResetAt(42L)).isNull();
        assertThat(provider.waitIfRateLimitLow(42L)).isFalse();
    }

    @Test
    void shouldPauseUntilTheResetWhenFewCallsAreLeft() throws Exception {
        Instant reset = Instant.now().plusMillis(300);
        when(gitHub.limitOf(42L)).thenReturn(count(5000, 3, reset));

        assertThat(provider.waitIfRateLimitLow(42L)).isTrue();

        assertThat(Instant.now()).isAfterOrEqualTo(reset);
    }

    @Test
    void shouldNotPauseWhenManyCallsAreLeft() throws Exception {
        when(gitHub.limitOf(42L)).thenReturn(count(5000, 4000, Instant.now().plusSeconds(3600)));

        assertThat(provider.waitIfRateLimitLow(42L)).isFalse();
    }

    private static Optional<RateLimitSnapshot> count(
            @Nullable Integer limit, @Nullable Integer remaining, @Nullable Instant resetAt) {
        return Optional.of(new RateLimitSnapshot(limit, remaining, resetAt, Instant.now(), null));
    }

    private static GitHubCalls.Access accessWith(HttpGraphQlClient client) {
        var access = mock(GitHubCalls.Access.class);
        when(access.graphQl(any(Duration.class))).thenReturn(client);
        return access;
    }
}
