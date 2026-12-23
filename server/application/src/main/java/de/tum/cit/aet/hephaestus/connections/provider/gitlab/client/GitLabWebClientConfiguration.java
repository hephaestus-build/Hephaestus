package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
class GitLabWebClientConfiguration {
    @Bean
    GitLabWebClients gitLabWebClients(
            ObjectProvider<WebClient.Builder> builders, ScmServerEndpointPolicy endpoints, MeterRegistry meters) {
        var limits = meters.counter(GitLabConnectionMetricNames.LIMITS);
        // A server or a proxy closes an idle connection without notice. A write that meets one ends unknown and is not
        // repeated, so a connection is idle for a short time only, and the one used last goes first.
        var connections = ConnectionProvider.builder("gitlab")
                .maxIdleTime(Duration.ofSeconds(20))
                .maxLifeTime(Duration.ofMinutes(3))
                .evictInBackground(Duration.ofMinutes(1))
                .lifo()
                .build();
        var connector = new ReactorClientHttpConnector(HttpClient.create(connections)
                .resolver(endpoints.resolverGroup())
                .followRedirect(false));
        return () -> builders.getObject()
                .clientConnector(connector)
                .filter((request, next) -> next.exchange(request).doOnNext(answer -> {
                    if (isLimit(answer)) limits.increment();
                }));
    }

    private static boolean isLimit(ClientResponse answer) {
        var signal = new ProviderReply.Signal(
                answer.statusCode().value(),
                ProviderReply.headersOf(answer.headers().asHttpHeaders()),
                List.of(),
                null,
                null);
        return ProviderReply.classify(signal, Instant.now()) instanceof ProviderReply.Throttled;
    }
}
