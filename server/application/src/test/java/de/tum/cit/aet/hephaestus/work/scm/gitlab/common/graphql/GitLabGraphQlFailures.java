package de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql;

import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabRateLimitTracker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

public final class GitLabGraphQlFailures {
    private GitLabGraphQlFailures() {}

    public static Throwable exhaustedBadGateway() {
        var config = new GitLabGraphQlConfig(
                new GitLabRateLimitTracker(new SimpleMeterRegistry()),
                new ScmServerEndpointPolicy(
                        new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of())),
                Clock.systemUTC(),
                new SimpleMeterRegistry());
        var request = ClientRequest.create(HttpMethod.POST, URI.create("https://gitlab.example.com/api/graphql"))
                .build();
        var failure = new AtomicReference<Throwable>();
        StepVerifier.withVirtualTime(() -> config.retryFilter()
                        .filter(
                                request,
                                ignored -> Mono.fromSupplier(() -> ClientResponse.create(HttpStatus.BAD_GATEWAY)
                                        .build())))
                .thenAwait(Duration.ofHours(1))
                .expectErrorSatisfies(failure::set)
                .verify();
        return Objects.requireNonNull(failure.get());
    }
}
