package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class InstallationRepositoryListingTest extends BaseUnitTest {

    @Test
    void shouldCountTheFailureThatEndsTheListing() {
        var tokens = mock(GitHubInstallationTokens.class);
        when(tokens.isAppConfigured()).thenReturn(true);
        var metrics = new SimpleMeterRegistry();
        var refused = WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.UNAUTHORIZED)
                        .body("{}")
                        .build()));
        var enumerator = new InstallationRepositoryListing(
                tokens, GitHubCallsFixture.over(refused, "token"), new GitHubExceptionClassifier(metrics));

        assertThat(enumerator.enumerate(7L)).isEmpty();

        assertThat(metrics.get("github.sync.errors.total")
                        .tag("category", "auth_error")
                        .counter()
                        .count())
                .isEqualTo(1);
    }
}
