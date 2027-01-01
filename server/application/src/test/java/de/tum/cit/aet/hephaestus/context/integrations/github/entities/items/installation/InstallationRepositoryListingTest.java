package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

class InstallationRepositoryListingTest extends BaseUnitTest {

    @Test
    void shouldCountTheFailureThatEndsTheListing() {
        var tokens = mock(GitHubApp.class);
        when(tokens.isAppConfigured()).thenReturn(true);
        var metrics = new SimpleMeterRegistry();
        ExchangeFilterFunction refused = (request, _) -> Mono.just(
                ClientResponse.create(HttpStatus.UNAUTHORIZED).body("{}").build());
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
